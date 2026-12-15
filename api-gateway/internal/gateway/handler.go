package gateway

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"math"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/jackc/pgx/v5"
	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/redis/go-redis/v9"
)

const (
	cacheTTLSeconds = 30
	resourcesPath   = "/api/v1/resources"
)

type Handler struct {
	db          *pgxpool.Pool
	rdb         *redis.Client
	upstreamURL string
	httpClient  *http.Client
}

type apiClient struct {
	ID            int
	PlanName      string
	MaxRequests   int
	WindowSeconds int
}

type recentLog struct {
	Time        string `json:"time"`
	Endpoint    string `json:"endpoint"`
	StatusCode  int    `json:"status_code"`
	CacheStatus string `json:"cache_status"`
	LatencyMs   int    `json:"latency_ms"`
}

type metricsResponse struct {
	TotalRequests   int         `json:"total_requests"`
	BlockedPercent  int         `json:"blocked_percent"`
	CacheHitPercent int         `json:"cache_hit_percent"`
	AvgLatencyMs    int         `json:"avg_latency_ms"`
	RecentLogs      []recentLog `json:"recent_logs"`
}

func NewHandler(db *pgxpool.Pool, rdb *redis.Client, upstreamURL string) *Handler {
	return &Handler{
		db:          db,
		rdb:         rdb,
		upstreamURL: strings.TrimRight(upstreamURL, "/"),
		httpClient: &http.Client{
			Timeout: 5 * time.Second,
		},
	}
}

// GET /health (sin X-API-Key, sin rate limit)
func (h *Handler) Health(w http.ResponseWriter, r *http.Request) {
	ctx, cancel := context.WithTimeout(r.Context(), 2*time.Second)
	defer cancel()

	redisStatus := "ok"
	if err := h.rdb.Ping(ctx).Err(); err != nil {
		redisStatus = "error"
	}

	pgStatus := "ok"
	if err := h.db.Ping(ctx); err != nil {
		pgStatus = "error"
	}

	overall := "ok"
	httpStatus := http.StatusOK
	if redisStatus != "ok" || pgStatus != "ok" {
		overall = "degraded"
		httpStatus = http.StatusServiceUnavailable
	}

	writeJSON(w, httpStatus, map[string]any{
		"status": overall,
		"services": map[string]string{
			"gateway":  "ok",
			"redis":    redisStatus,
			"postgres": pgStatus,
		},
	})
}

// GET /api/v1/resources (requiere X-API-Key, rate limit INCR+EXPIRE, caché SETEX y log síncrono)
func (h *Handler) Resources(w http.ResponseWriter, r *http.Request) {
	start := time.Now()
	ctx := r.Context()

	client, ok := h.authenticate(w, r)
	if !ok {
		return
	}

	// 1. Rate Limit en Redis con INCR + EXPIRE en rl:{client_id}:{ruta}
	rlKey := fmt.Sprintf("rl:%d:%s", client.ID, r.URL.Path)
	window := time.Duration(client.WindowSeconds) * time.Second

	count, err := h.rdb.Incr(ctx, rlKey).Result()
	if err != nil {
		writeJSON(w, http.StatusServiceUnavailable, map[string]string{
			"error":   "redis_error",
			"message": "Error evaluando límite de peticiones",
		})
		return
	}

	if count == 1 {
		if err := h.rdb.Expire(ctx, rlKey, window).Err(); err != nil {
			log.Printf("error asignando EXPIRE en Redis: %v", err)
		}
	}

	ttl, err := h.rdb.TTL(ctx, rlKey).Result()
	var resetSeconds int64
	if err != nil || ttl <= 0 {
		_ = h.rdb.Expire(ctx, rlKey, window).Err()
		resetSeconds = int64(client.WindowSeconds)
	} else {
		resetSeconds = int64(math.Ceil(ttl.Seconds()))
	}

	remaining := int64(client.MaxRequests) - count
	if remaining < 0 {
		remaining = 0
	}

	w.Header().Set("X-RateLimit-Limit", strconv.Itoa(client.MaxRequests))
	w.Header().Set("X-RateLimit-Remaining", strconv.FormatInt(remaining, 10))
	w.Header().Set("X-RateLimit-Reset", strconv.FormatInt(resetSeconds, 10))

	if count > int64(client.MaxRequests) {
		w.Header().Set("X-RateLimit-Remaining", "0")
		w.Header().Set("X-Cache", "BYPASS")

		latencyMs := int(time.Since(start).Milliseconds())
		h.saveLogSync(ctx, client.ID, resourcesPath, http.StatusTooManyRequests, "BYPASS", latencyMs)

		writeJSON(w, http.StatusTooManyRequests, map[string]any{
			"error":       "rate_limit",
			"message":     "Límite excedido",
			"retry_after": resetSeconds,
		})
		return
	}

	// 2. Consulta de caché en Redis (cache:GET:/api/v1/resources, TTL 30 s)
	cacheKey := "cache:GET:/api/v1/resources"
	cachedPayload, err := h.rdb.Get(ctx, cacheKey).Result()
	if err == nil {
		latencyMs := int(time.Since(start).Milliseconds())
		w.Header().Set("X-Cache", "HIT")
		h.saveLogSync(ctx, client.ID, resourcesPath, http.StatusOK, "HIT", latencyMs)

		writeJSON(w, http.StatusOK, map[string]any{
			"data":       json.RawMessage(strings.TrimSpace(cachedPayload)),
			"latency_ms": latencyMs,
		})
		return
	}
	if !errors.Is(err, redis.Nil) {
		log.Printf("error leyendo caché en Redis: %v", err)
	}

	// 3. En MISS: consultar upstream-service y guardar en Redis con SETEX
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, h.upstreamURL+"/resources", nil)
	if err != nil {
		latencyMs := int(time.Since(start).Milliseconds())
		w.Header().Set("X-Cache", "BYPASS")
		h.saveLogSync(ctx, client.ID, resourcesPath, http.StatusBadGateway, "BYPASS", latencyMs)
		writeJSON(w, http.StatusBadGateway, map[string]string{
			"error":   "upstream_error",
			"message": "Error preparando solicitud al servicio upstream",
		})
		return
	}

	resp, err := h.httpClient.Do(req)
	if err != nil || resp.StatusCode != http.StatusOK {
		if resp != nil {
			resp.Body.Close()
		}
		latencyMs := int(time.Since(start).Milliseconds())
		w.Header().Set("X-Cache", "BYPASS")
		h.saveLogSync(ctx, client.ID, resourcesPath, http.StatusBadGateway, "BYPASS", latencyMs)
		writeJSON(w, http.StatusBadGateway, map[string]string{
			"error":   "upstream_error",
			"message": "No se pudo obtener respuesta de upstream-service",
		})
		return
	}
	defer resp.Body.Close()

	bodyBytes, err := io.ReadAll(resp.Body)
	if err != nil {
		latencyMs := int(time.Since(start).Milliseconds())
		w.Header().Set("X-Cache", "BYPASS")
		h.saveLogSync(ctx, client.ID, resourcesPath, http.StatusBadGateway, "BYPASS", latencyMs)
		writeJSON(w, http.StatusBadGateway, map[string]string{
			"error":   "upstream_error",
			"message": "Error leyendo respuesta de upstream-service",
		})
		return
	}

	cleanBody := strings.TrimSpace(string(bodyBytes))
	if err := h.rdb.SetEx(ctx, cacheKey, cleanBody, cacheTTLSeconds*time.Second).Err(); err != nil {
		log.Printf("error guardando caché con SETEX en Redis: %v", err)
	}

	latencyMs := int(time.Since(start).Milliseconds())
	w.Header().Set("X-Cache", "MISS")
	h.saveLogSync(ctx, client.ID, resourcesPath, http.StatusOK, "MISS", latencyMs)

	writeJSON(w, http.StatusOK, map[string]any{
		"data":       json.RawMessage(cleanBody),
		"latency_ms": latencyMs,
	})
}

// GET /api/v1/metrics (requiere X-API-Key, sin rate limit)
func (h *Handler) Metrics(w http.ResponseWriter, r *http.Request) {
	if _, ok := h.authenticate(w, r); !ok {
		return
	}

	ctx := r.Context()
	var res metricsResponse
	res.RecentLogs = make([]recentLog, 0)

	err := h.db.QueryRow(ctx, `
		SELECT
			COUNT(*)::INT AS total_requests,
			COALESCE(ROUND(100.0 * COUNT(*) FILTER (WHERE status_code = 429) / NULLIF(COUNT(*), 0)), 0)::INT AS blocked_percent,
			COALESCE(ROUND(100.0 * COUNT(*) FILTER (WHERE cache_status = 'HIT') / NULLIF(COUNT(*), 0)), 0)::INT AS cache_hit_percent,
			COALESCE(ROUND(AVG(latency_ms)), 0)::INT AS avg_latency_ms
		FROM request_logs
	`).Scan(&res.TotalRequests, &res.BlockedPercent, &res.CacheHitPercent, &res.AvgLatencyMs)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{
			"error":   "metrics_error",
			"message": "Error calculando métricas",
		})
		return
	}

	rows, err := h.db.Query(ctx, `
		SELECT
			TO_CHAR(created_at AT TIME ZONE 'America/Mexico_City', 'HH24:MI:SS') AS log_time,
			endpoint,
			status_code,
			cache_status,
			latency_ms
		FROM request_logs
		ORDER BY created_at DESC, id DESC
		LIMIT 10
	`)
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{
			"error":   "metrics_error",
			"message": "Error consultando registros recientes",
		})
		return
	}
	defer rows.Close()

	for rows.Next() {
		var item recentLog
		if err := rows.Scan(&item.Time, &item.Endpoint, &item.StatusCode, &item.CacheStatus, &item.LatencyMs); err != nil {
			writeJSON(w, http.StatusInternalServerError, map[string]string{
				"error":   "metrics_error",
				"message": "Error leyendo registros recientes",
			})
			return
		}
		item.Endpoint = strings.TrimPrefix(item.Endpoint, "/api/v1")
		res.RecentLogs = append(res.RecentLogs, item)
	}

	writeJSON(w, http.StatusOK, res)
}

func (h *Handler) authenticate(w http.ResponseWriter, r *http.Request) (*apiClient, bool) {
	apiKey := strings.TrimSpace(r.Header.Get("X-API-Key"))
	if apiKey == "" {
		writeJSON(w, http.StatusUnauthorized, map[string]string{
			"error":   "unauthorized",
			"message": "Encabezado X-API-Key requerido",
		})
		return nil, false
	}

	var client apiClient
	err := h.db.QueryRow(r.Context(), `
		SELECT c.id, p.name, p.max_requests, p.window_seconds
		FROM api_clients c
		JOIN rate_limit_plans p ON p.id = c.plan_id
		WHERE c.api_key = $1
	`, apiKey).Scan(&client.ID, &client.PlanName, &client.MaxRequests, &client.WindowSeconds)
	if errors.Is(err, pgx.ErrNoRows) {
		writeJSON(w, http.StatusUnauthorized, map[string]string{
			"error":   "unauthorized",
			"message": "API Key inválida",
		})
		return nil, false
	}
	if err != nil {
		writeJSON(w, http.StatusInternalServerError, map[string]string{
			"error":   "auth_error",
			"message": "Error validando API Key",
		})
		return nil, false
	}

	return &client, true
}

func (h *Handler) saveLogSync(ctx context.Context, clientID int, endpoint string, statusCode int, cacheStatus string, latencyMs int) {
	_, err := h.db.Exec(ctx, `
		INSERT INTO request_logs (client_id, endpoint, status_code, cache_status, latency_ms)
		VALUES ($1, $2, $3, $4, $5)
	`, clientID, endpoint, statusCode, cacheStatus, latencyMs)
	if err != nil {
		log.Printf("error insertando en request_logs: %v", err)
	}
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}