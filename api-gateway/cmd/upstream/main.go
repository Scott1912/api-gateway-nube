package main

import (
	"encoding/json"
	"log"
	"net/http"
	"os"
	"time"
)

type Resource struct {
	ID     int    `json:"id"`
	Name   string `json:"name"`
	Status string `json:"status"`
}

func main() {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /resources", func(w http.ResponseWriter, r *http.Request) {
		// Retardo simulado de ~25 ms para evidenciar la mejora de latencia con Redis
		time.Sleep(25 * time.Millisecond)

		resources := []Resource{
			{ID: 1, Name: "Nodo Cloud CDMX", Status: "active"},
			{ID: 2, Name: "Nodo Cloud MTY", Status: "active"},
		}

		w.Header().Set("Content-Type", "application/json")
		w.WriteHeader(http.StatusOK)
		_ = json.NewEncoder(w).Encode(resources)
	})

	port := os.Getenv("PORT")
	if port == "" {
		port = "8081"
	}

	log.Printf("upstream-service escuchando en :%s", port)
	log.Fatal(http.ListenAndServe(":"+port, mux))
}