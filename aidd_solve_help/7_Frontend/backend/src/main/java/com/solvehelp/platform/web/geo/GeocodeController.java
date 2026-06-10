package com.solvehelp.platform.web.geo;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Прокси к 2GIS Catalog API (гео-/обратное геокодирование), чтобы не упираться в CORS в браузере.
 */
@RestController
public class GeocodeController {

    private static final String CATALOG_BASE = "https://catalog.api.2gis.com/3.0/items/geocode";
    private static final String FIELDS = "items.point,items.full_name,items.address_name";

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    @Value("${app.two-gis-api-key:}")
    private String apiKey;

    @GetMapping(value = "/geocode/forward", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> forward(@RequestParam("q") String q) {
        if (apiKey == null || apiKey.isBlank()) {
            return ResponseEntity.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"two_gis_api_key_missing\"}");
        }
        try {
            String url = CATALOG_BASE
                    + "?q=" + URLEncoder.encode(q, StandardCharsets.UTF_8)
                    + "&fields=" + URLEncoder.encode(FIELDS, StandardCharsets.UTF_8)
                    + "&key=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8);
            return fetch(url);
        } catch (Exception e) {
            return ResponseEntity.status(502)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"geocode_failed\",\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    @GetMapping(value = "/geocode/reverse", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<String> reverse(@RequestParam double lat, @RequestParam double lon) {
        if (apiKey == null || apiKey.isBlank()) {
            return ResponseEntity.status(503)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"two_gis_api_key_missing\"}");
        }
        try {
            // https://docs.2gis.com/api/search/geocoder/overview — обратное геокодирование: lat и lon в query
            String url = CATALOG_BASE
                    + "?lat=" + URLEncoder.encode(String.valueOf(lat), StandardCharsets.UTF_8)
                    + "&lon=" + URLEncoder.encode(String.valueOf(lon), StandardCharsets.UTF_8)
                    + "&fields=" + URLEncoder.encode(FIELDS, StandardCharsets.UTF_8)
                    + "&key=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8);
            return fetch(url);
        } catch (Exception e) {
            return ResponseEntity.status(502)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("{\"error\":\"reverse_geocode_failed\",\"message\":\"" + escapeJson(e.getMessage()) + "\"}");
        }
    }

    private ResponseEntity<String> fetch(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(12))
                .GET()
                .build();
        HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        MediaType json = MediaType.APPLICATION_JSON;
        if (res.statusCode() >= 200 && res.statusCode() < 300) {
            return ResponseEntity.ok().contentType(json).body(res.body());
        }
        return ResponseEntity.status(res.statusCode()).contentType(json).body(res.body());
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }
}
