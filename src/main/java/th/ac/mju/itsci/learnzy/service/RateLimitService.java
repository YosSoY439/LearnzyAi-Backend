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

    // Separate buckets so unauthenticated login/guest floods never exhaust authenticated chat capacity.
    private final ConcurrentHashMap<String, Deque<Long>> chatTimestamps = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Deque<Long>> authTimestamps = new ConcurrentHashMap<>();
    private final AtomicInteger opsSinceSweep = new AtomicInteger(0);

    @Value("${learnzy.ratelimit.chat-per-minute:12}")
    private int chatRequestsPerMinute = 12;

    @Value("${learnzy.ratelimit.login-per-minute:300}")
    private int loginRequestsPerMinute = 300;

    @Value("${learnzy.ratelimit.register-per-minute:150}")
    private int registerRequestsPerMinute = 150;

    public void checkChatQuota(String userKey) {
        ConcurrentHashMap<String, Deque<Long>> bucket = (userKey != null && userKey.startsWith("guest:"))
                ? authTimestamps : chatTimestamps;
        checkQuota(bucket, userKey, chatRequestsPerMinute,
                "ส่งข้อความถี่เกินไป (จำกัด " + chatRequestsPerMinute + " ข้อความ/นาที) กรุณารอสักครู่แล้วลองใหม่");
    }

    public void checkLoginQuota(String clientKey) {
        checkQuota(authTimestamps, "login:" + clientKey, loginRequestsPerMinute,
                "พยายามเข้าสู่ระบบถี่เกินไป กรุณารอสัก 1 นาทีแล้วลองใหม่");
    }

    public void checkRegisterQuota(String clientIp) {
        checkQuota(authTimestamps, "reg:" + clientIp, registerRequestsPerMinute,
                "สมัครสมาชิกถี่เกินไป กรุณารอสัก 1 นาทีแล้วลองใหม่");
    }

    private void checkQuota(ConcurrentHashMap<String, Deque<Long>> store, String key, int limitPerMinute, String message) {
        if (key == null || key.isBlank() || limitPerMinute <= 0) return;
        long now = System.currentTimeMillis();
        long windowStart = now - WINDOW_MS;
        if (opsSinceSweep.incrementAndGet() >= 256 || store.size() >= MAX_TRACKED_KEYS) {
            opsSinceSweep.set(0);
            sweepExpired(store, windowStart);
        }
        // shortcut: in-memory map capped at 10,000 keys per bucket; move to Redis if running multiple backend replicas.
        if (store.size() >= MAX_TRACKED_KEYS && !store.containsKey(key)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
        }
        final boolean[] exceeded = {false};
        store.compute(key, (k, existing) -> {
            Deque<Long> timestamps = existing == null ? new ArrayDeque<>() : existing;
            while (!timestamps.isEmpty() && timestamps.peekFirst() < windowStart) {
                timestamps.pollFirst();
            }
            if (timestamps.size() >= limitPerMinute) {
                exceeded[0] = true;
                return timestamps;
            }
            timestamps.addLast(now);
            return timestamps;
        });
        if (exceeded[0]) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, message);
        }
    }

    private void sweepExpired(ConcurrentHashMap<String, Deque<Long>> store, long windowStart) {
        for (String k : store.keySet()) {
            store.computeIfPresent(k, (key, deque) -> {
                while (!deque.isEmpty() && deque.peekFirst() < windowStart) {
                    deque.pollFirst();
                }
                return deque.isEmpty() ? null : deque;
            });
        }
    }
}
