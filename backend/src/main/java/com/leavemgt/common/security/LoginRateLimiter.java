package com.leavemgt.common.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class LoginRateLimiter {

    @Value("${app.auth.max-failed-attempts:5}")
    private int maxFailedAttempts;

    @Value("${app.auth.base-backoff-seconds:5}")
    private long baseBackoffSeconds = 5;

    @Value("${app.auth.lockout-duration-minutes:15}")
    private int lockoutDurationMinutes;

    @Value("${app.auth.rate-limiter.max-entries:10000}")
    private int maxEntries;

    private static class AttemptDetails {
        int attempts;
        Instant lockoutUntil;
        Instant lastAttemptAt;

        AttemptDetails(int attempts) {
            this.attempts = attempts;
            this.lockoutUntil = null;
            this.lastAttemptAt = Instant.now();
        }
    }

    private final ConcurrentHashMap<String, AttemptDetails> attemptsMap = new ConcurrentHashMap<>();

    public boolean isBlocked(String key) {
        AttemptDetails details = attemptsMap.get(key);
        if (details == null) {
            return false;
        }

        if (details.lockoutUntil != null) {
            return Instant.now().isBefore(details.lockoutUntil);
        }

        return false;
    }

    public long getRemainingCooldownSeconds(String key) {
        AttemptDetails details = attemptsMap.get(key);
        if (details == null || details.lockoutUntil == null) {
            return 0L;
        }
        long seconds = Duration.between(Instant.now(), details.lockoutUntil).getSeconds();
        return Math.max(0L, seconds + 1);
    }

    public void recordFailedAttempt(String key) {
        if (attemptsMap.size() >= maxEntries) {
            cleanupExpired();
            if (attemptsMap.size() >= maxEntries) {
                // Memory guard: do not allow unbounded growth beyond limit
                return;
            }
        }

        attemptsMap.compute(key, (k, details) -> {
            Instant now = Instant.now();
            if (details == null) {
                details = new AttemptDetails(1);
            } else {
                // Reset stale counter after extended inactivity
                long staleWindowSeconds = Math.max(60L, lockoutDurationMinutes * 60L);
                if (details.lastAttemptAt != null && now.isAfter(details.lastAttemptAt.plusSeconds(staleWindowSeconds))) {
                    details = new AttemptDetails(1);
                } else {
                    details.attempts++;
                    details.lastAttemptAt = now;
                }
            }

            if (details.attempts >= maxFailedAttempts) {
                long base = Math.max(1L, baseBackoffSeconds);
                long maxCooldown = Math.max(base, lockoutDurationMinutes * 60L);
                int exponent = Math.min(details.attempts - maxFailedAttempts, 10);
                long delaySeconds = Math.min(maxCooldown, base * (1L << exponent));
                details.lockoutUntil = now.plusSeconds(delaySeconds);
            }
            return details;
        });
    }

    public void reset(String key) {
        attemptsMap.remove(key);
    }

    public boolean isOverCeiling(String key, int maxAttemptsInWindow, long windowSeconds) {
        AttemptDetails details = attemptsMap.get(key);
        if (details == null || details.lastAttemptAt == null) {
            return false;
        }
        if (Instant.now().isAfter(details.lastAttemptAt.plusSeconds(windowSeconds))) {
            attemptsMap.remove(key);
            return false;
        }
        return details.attempts >= maxAttemptsInWindow;
    }

    public void recordAttemptInWindow(String key, long windowSeconds) {
        if (attemptsMap.size() >= maxEntries) {
            cleanupExpired();
            if (attemptsMap.size() >= maxEntries) {
                return;
            }
        }
        attemptsMap.compute(key, (k, details) -> {
            Instant now = Instant.now();
            if (details == null || details.lastAttemptAt == null || now.isAfter(details.lastAttemptAt.plusSeconds(windowSeconds))) {
                return new AttemptDetails(1);
            }
            details.attempts++;
            details.lastAttemptAt = now;
            return details;
        });
    }

    /**
     * Clears rate-limit records for a given email address (e.g. upon admin unlock/password reset).
     */
    public void resetForEmail(String email) {
        if (email == null || email.isBlank()) {
            return;
        }
        String normalized = email.toLowerCase().trim();
        String suffix = ":" + normalized;
        attemptsMap.keySet().removeIf(k -> k.equals("acct:" + normalized) || k.endsWith(suffix));
    }

    public boolean isEmailLocked(String email) {
        if (email == null || email.isBlank()) {
            return false;
        }
        String suffix = ":" + email.toLowerCase().trim();
        return attemptsMap.entrySet().stream()
                .filter(e -> e.getKey().equals("acct:" + email.toLowerCase().trim()) || e.getKey().endsWith(suffix))
                .anyMatch(e -> e.getValue().lockoutUntil != null && Instant.now().isBefore(e.getValue().lockoutUntil));
    }

    private void cleanupExpired() {
        Instant now = Instant.now();
        attemptsMap.entrySet().removeIf(entry -> {
            AttemptDetails d = entry.getValue();
            boolean lockoutPassed = d.lockoutUntil != null && now.isAfter(d.lockoutUntil.plusSeconds(lockoutDurationMinutes * 60L));
            boolean inactive = d.lastAttemptAt != null && now.isAfter(d.lastAttemptAt.plusSeconds(lockoutDurationMinutes * 60L));
            return lockoutPassed || inactive;
        });
    }
}
