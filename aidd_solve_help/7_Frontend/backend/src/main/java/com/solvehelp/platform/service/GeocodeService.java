package com.solvehelp.platform.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Прямое геокодирование через 2GIS Catalog API (серверная сторона).
 * Нужно, чтобы координаты объявления совпадали с полным адресом (включая дом),
 * а не оставались на точке улицы/GPS с формы.
 */
@Service
public class GeocodeService {

    private static final String CATALOG_BASE = "https://catalog.api.2gis.com/3.0/items/geocode";
    private static final String FIELDS = "items.point,items.full_name,items.address_name";
    /** «д. 162», «дом 5А», хвост «, 162» / «, 162А». */
    private static final Pattern HOUSE_IN_ADDRESS = Pattern.compile(
            "(?i)(?:\\bд(?:ом)?\\.?\\s*\\d+[а-яa-z]?\\b|,\\s*\\d+[а-яa-z]?\\s*$)"
    );

    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${app.two-gis-api-key:}")
    private String apiKey;

    public record LatLon(BigDecimal lat, BigDecimal lon) {}

    public boolean addressLooksLikeBuilding(String address) {
        if (address == null || address.isBlank()) return false;
        return HOUSE_IN_ADDRESS.matcher(address.trim()).find();
    }

    /**
     * Если в адресе есть номер дома — берём точку из 2GIS по полному адресу.
     * Иначе оставляем координаты клиента (улица / пин на карте).
     */
    public LatLon resolveForListing(String address, BigDecimal clientLat, BigDecimal clientLon) {
        if (addressLooksLikeBuilding(address)) {
            Optional<LatLon> hit = forward(address.trim());
            if (hit.isPresent()) return hit.get();
        }
        return new LatLon(clientLat, clientLon);
    }

    public Optional<LatLon> forward(String q) {
        if (apiKey == null || apiKey.isBlank() || q == null || q.isBlank()) {
            return Optional.empty();
        }
        try {
            String url = CATALOG_BASE
                    + "?q=" + URLEncoder.encode(q.trim(), StandardCharsets.UTF_8)
                    + "&fields=" + URLEncoder.encode(FIELDS, StandardCharsets.UTF_8)
                    + "&key=" + URLEncoder.encode(apiKey, StandardCharsets.UTF_8);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofSeconds(12))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                return Optional.empty();
            }
            JsonNode root = objectMapper.readTree(resp.body());
            JsonNode items = root.path("result").path("items");
            if (!items.isArray() || items.isEmpty()) {
                items = root.path("items");
            }
            if (!items.isArray() || items.isEmpty()) {
                return Optional.empty();
            }
            JsonNode point = items.get(0).path("point");
            if (!point.has("lat") || !point.has("lon")) {
                return Optional.empty();
            }
            BigDecimal lat = point.get("lat").decimalValue();
            BigDecimal lon = point.get("lon").decimalValue();
            return Optional.of(new LatLon(lat, lon));
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
