package main

import (
	"context"
	"log"
	"net/http"
	"os"
	"time"

	"api-gateway/internal/gateway"

	"github.com/jackc/pgx/v5/pgxpool"
	"github.com/redis/go-redis/v9"
)

func main() {
	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	dsn := getEnv("DATABASE_URL", "postgres://gateway_user:gateway_pass@postgres:5432/gateway_db?sslmode=disable")
	pool, err := pgxpool.New(ctx, dsn)
	if err != nil {
		log.Fatalf("error inicializando pool PostgreSQL: %v", err)
	}
	defer pool.Close()

	if err := pool.Ping(ctx); err != nil {
		log.Fatalf("no se pudo conectar a PostgreSQL: %v", err)
	}
	log.Println("Conexión exitosa a PostgreSQL")

	redisAddr := getEnv("REDIS_ADDR", "redis:6379")
	rdb := redis.NewClient(&redis.Options{Addr: redisAddr})
	defer rdb.Close()

	if err := rdb.Ping(ctx).Err(); err != nil {
		log.Fatalf("no se pudo conectar a Redis: %v", err)
	}
	log.Println("Conexión exitosa a Redis")

	upstreamURL := getEnv("UPSTREAM_URL", "http://upstream-service:8081")
	h := gateway.NewHandler(pool, rdb, upstreamURL)

	mux := http.NewServeMux()
	mux.HandleFunc("GET /health", h.Health)
	mux.HandleFunc("GET /api/v1/resources", h.Resources)
	mux.HandleFunc("GET /api/v1/metrics", h.Metrics)

	port := getEnv("PORT", "8080")
	log.Printf("api-gateway escuchando en :%s", port)
	log.Fatal(http.ListenAndServe(":"+port, mux))
}

func getEnv(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}