package com.solvehelp.platform.web.room;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.solvehelp.platform.domain.User;
import com.solvehelp.platform.repository.UserRepository;
import com.solvehelp.platform.security.JwtUtil;
import com.solvehelp.platform.service.ChildProfilePolicy;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Общая комната только для детских аккаунтов. Взрослый токен соединение не получает.
 */
@Component
public class ChildRoomHandler extends TextWebSocketHandler {

    private static final int MAX_PLAYERS = 12;
    private static final int MAX_ROOMS = 40;
    private static final Set<String> CHARACTERS = Set.of("fox", "bear", "eagle");
    private static final Set<String> EMOTES = Set.of("", "wave", "bow", "dance");

    private final JwtUtil jwtUtil;
    private final UserRepository userRepository;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Object lock = new Object();
    private final List<Room> rooms = new ArrayList<>();
    private final List<Seat> pending = new ArrayList<>();
    private final ScheduledExecutorService tick = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread thread = new Thread(r, "child-room");
        thread.setDaemon(true);
        return thread;
    });
    private int nextRoom = 1;

    public ChildRoomHandler(JwtUtil jwtUtil, UserRepository userRepository) {
        this.jwtUtil = jwtUtil;
        this.userRepository = userRepository;
    }

    @PostConstruct
    void start() {
        tick.scheduleAtFixedRate(this::broadcast, 100, 100, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() {
        tick.shutdownNow();
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        synchronized (lock) {
            Seat seat = new Seat(session);
            session.getAttributes().put("seat", seat);
            pending.add(seat);
        }
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        if (message.getPayloadLength() > 4000) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        JsonNode node;
        try {
            node = mapper.readTree(message.getPayload());
        } catch (Exception ex) {
            session.close(CloseStatus.BAD_DATA);
            return;
        }
        Seat seat = seatOf(session);
        if (seat == null) {
            session.close(CloseStatus.SERVER_ERROR);
            return;
        }
        String type = node.path("type").asText("");
        if (!seat.authed) {
            if (!"auth".equals(type)) {
                session.close(CloseStatus.POLICY_VIOLATION);
                return;
            }
            authenticate(session, seat, node.path("token").asText(""));
            return;
        }
        if ("state".equals(type)) {
            applyState(seat, node);
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        synchronized (lock) {
            pending.removeIf(seat -> seat.session.getId().equals(session.getId()));
            rooms.forEach(room -> room.seats.removeIf(seat -> seat.session.getId().equals(session.getId())));
            rooms.removeIf(room -> room.seats.isEmpty());
        }
    }

    private void authenticate(WebSocketSession session, Seat seat, String token) throws IOException {
        if (token.isBlank() || token.length() > 4000) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        User user;
        try {
            JwtUtil.JwtClaims claims = jwtUtil.parseToken(token, JwtUtil.TYPE_ACCESS);
            user = userRepository.findById(claims.userId()).orElse(null);
        } catch (Exception ex) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        if (user == null || !user.isAccountActive() || !ChildProfilePolicy.isChildAccount(user)) {
            session.close(CloseStatus.POLICY_VIOLATION);
            return;
        }
        String welcome;
        synchronized (lock) {
            if (seat.authed) return;
            pending.remove(seat);
            Room room = rooms.stream().filter(item -> item.seats.size() < MAX_PLAYERS).findFirst().orElse(null);
            if (room == null) {
                if (rooms.size() >= MAX_ROOMS) {
                    session.close(CloseStatus.SERVICE_OVERLOAD);
                    return;
                }
                room = new Room(Integer.toString(nextRoom++));
                rooms.add(room);
            }
            seat.authed = true;
            seat.roomId = room.id;
            room.seats.add(seat);
            int count = room.seats.size();
            welcome = mapper.writeValueAsString(Map.of(
                    "type", "welcome",
                    "id", seat.id,
                    "roomId", room.id,
                    "count", count,
                    "max", MAX_PLAYERS
            ));
        }
        send(session, welcome);
    }

    private void applyState(Seat seat, JsonNode node) {
        long now = System.currentTimeMillis();
        synchronized (lock) {
        if (now - seat.lastStateMs < 80) return;
        seat.lastStateMs = now;
        seat.x = clamp(node.get("x"), -40, 40, seat.x);
        seat.y = clamp(node.get("y"), 0, 8, seat.y);
        seat.z = clamp(node.get("z"), -12, 30, seat.z);
        seat.yaw = clamp(node.get("yaw"), -7, 7, seat.yaw);
        String character = node.path("character").asText("fox");
        if (CHARACTERS.contains(character)) seat.character = character;
        String emote = node.path("emote").asText("");
        seat.emote = EMOTES.contains(emote) ? emote : "";
        seat.moving = node.path("moving").asBoolean(false);
        }
    }

    private void broadcast() {
        List<Outbound> batch = new ArrayList<>();
        List<WebSocketSession> expired = new ArrayList<>();
        long now = System.currentTimeMillis();
        try {
            synchronized (lock) {
                for (Seat seat : pending) {
                    if (!seat.authed && now - seat.openedAt > 5000) expired.add(seat.session);
                }
                pending.removeIf(seat -> !seat.session.isOpen());
                rooms.forEach(room -> room.seats.removeIf(seat -> !seat.session.isOpen()));
                rooms.removeIf(room -> room.seats.isEmpty());
                for (Room room : rooms) {
                    List<Seat> live = room.seats.stream().filter(seat -> seat.authed).toList();
                    List<Map<String, Object>> players = new ArrayList<>();
                    for (Seat seat : live) {
                        Map<String, Object> player = new LinkedHashMap<>();
                        player.put("id", seat.id);
                        player.put("x", seat.x);
                        player.put("y", seat.y);
                        player.put("z", seat.z);
                        player.put("yaw", seat.yaw);
                        player.put("character", seat.character);
                        player.put("emote", seat.emote);
                        player.put("moving", seat.moving);
                        players.add(player);
                    }
                    String json = mapper.writeValueAsString(Map.of(
                            "type", "peers",
                            "roomId", room.id,
                            "count", live.size(),
                            "max", MAX_PLAYERS,
                            "players", players
                    ));
                    for (Seat seat : live) batch.add(new Outbound(seat.session, json));
                }
            }
        } catch (Exception ignored) {
            return;
        }
        for (WebSocketSession session : expired) {
            try {
                session.close(CloseStatus.POLICY_VIOLATION);
            } catch (IOException ignored) {
                // соединение уже закрыто
            }
        }
        for (Outbound outbound : batch) send(outbound.session, outbound.json);
    }

    private static Seat seatOf(WebSocketSession session) {
        Object value = session.getAttributes().get("seat");
        return value instanceof Seat seat ? seat : null;
    }

    private static double clamp(JsonNode node, double min, double max, double fallback) {
        if (node == null || !node.isNumber()) return fallback;
        double value = node.asDouble();
        if (Double.isNaN(value) || Double.isInfinite(value)) return fallback;
        return Math.max(min, Math.min(max, value));
    }

    private static void send(WebSocketSession session, String json) {
        if (!session.isOpen()) return;
        synchronized (session) {
            try {
                session.sendMessage(new TextMessage(json));
            } catch (IOException ex) {
                try {
                    session.close(CloseStatus.SERVER_ERROR);
                } catch (IOException ignored) {
                    // соединение уже закрыто
                }
            }
        }
    }

    private static final class Room {
        final String id;
        final List<Seat> seats = new ArrayList<>();

        Room(String id) {
            this.id = id;
        }
    }

    private static final class Seat {
        final WebSocketSession session;
        final String id;
        final long openedAt = System.currentTimeMillis();
        boolean authed;
        String roomId = "";
        double x;
        double y;
        double z = 2;
        double yaw;
        String character = "fox";
        String emote = "";
        boolean moving;
        long lastStateMs;

        Seat(WebSocketSession session) {
            this.session = session;
            this.id = session.getId();
        }
    }

    private record Outbound(WebSocketSession session, String json) {}
}
