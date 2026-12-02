package th.ac.mju.itsci.learnzy.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class RateLimitService {

    private static final int MAX_TRACKED_KEYS = 10_000;
    private static final long WINDOW_MS = 60_000L;

    private final ConcurrentHashMap<String, Deque<Long>> requestTimestamps = new ConcurrentHashMap<>();
    private final AtomicInteger opsSinceSweep = new AtomicInteger(0);

    @Value("${learnzy.ratelimit.chat-per-minute:12}")
    private int chatRequestsPerMinute = 12;

    @Value("${learnzy.ratelimit.login-per-minute:20}")
    private int loginRequestsPerMinute = 20;

    public void checkChatQuota(String userKey) {
        checkQuota(userKey, chatRequestsPerMinute,
                "ส่งข้อความถี่เกินไป (จำกัด " + chatRequestsPerMinute + " ข้อความ/นาที) กรุณารอสักครู่แล้วลองใหม่");
    }

    public void checkLoginQuota(String clientKey) {
        checkQuota("login:" + clientKey, loginRequestsPerMinute,
                "พยายามเข้าสู่ระบบถี่เกินไป กรุณารอสัก 1 นาทีแล้วลองใหม่");
    }

    private void checkQuota(String key, int limitPerMinute, String message) {
        if (key == null || key.isBlank() || limitPerMinute <= 0) return;
        long now = System.currentTimeMillis();
        long windowStart = now - WINDOW_MS;
        if (opsSinceSweep.incrementAndGet() >= 256 || requestTimestamps.size() >= MAX_TRACKED_KEYS) {
            opsSinceSweep.set(0);
            sweepExpired(windowStart);
        }
        // shortcut: in-memory map capped at 10,000 keys; move to Redis if running multiple backend replicas.
        if (requestTimestamps.size() >= MAX_TRACKED_KEYS && !requestTimestamps.containsKey(key)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
        }
        Deque<Long> timestamps = requestTimestamps.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (timestamps) {
            while (!timestamps.isEmpty() && timestamps.peekFirst() < windowStart) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= limitPerMinute) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
            }
            timestamps.addLast(now);
        }
    }

    private void sweepExpired(long windowStart) {
        requestTimestamps.forEach((k, deque) -> {
            synchronized (deque) {
                while (!deque.isEmpty() && deque.peekFirst() < windowStart) {
                    deque.pollFirst();
                }
                if (deque.isEmpty()) {
                    requestTimestamps.remove(k, deque);
                }
            }
        });
    }
}
