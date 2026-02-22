package com.gateway.ratelimiter.filter;

import org.springframework.cloud.gateway.filter.GatewayFilter;
import org.springframework.cloud.gateway.filter.factory.AbstractGatewayFilterFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.Collections;
import java.util.UUID;

/**
 * Custom rate-limiting gateway filter factory supporting two algorithms:
 * <ul>
 *   <li><b>fixed</b> – Fixed Bucket (window-based counter with TTL)</li>
 *   <li><b>sliding</b> – Sliding Window (ZSET with timestamp scoring)</li>
 * </ul>
 *
 * <p>Configuration is per-route via {@code application.properties}:</p>
 * <pre>
 * spring.cloud.gateway.routes[n].filters[0].name=CustomRateLimiter
 * spring.cloud.gateway.routes[n].filters[0].args.type=fixed|sliding
 * spring.cloud.gateway.routes[n].filters[0].args.capacity=100
 * spring.cloud.gateway.routes[n].filters[0].args.window=60
 * </pre>
 *
 * <p>All state is stored in Redis; safe for horizontal scaling across pods.</p>
 */
@Component
public class CustomRateLimiterGatewayFilterFactory
        extends AbstractGatewayFilterFactory<CustomRateLimiterGatewayFilterFactory.Config> {

    private static final String HEADER_RETRY_AFTER = "Retry-After";
    private static final String HEADER_REMAINING = "X-RateLimit-Remaining";
    private static final String HEADER_LIMIT = "X-RateLimit-Limit";

    private final ReactiveStringRedisTemplate redisTemplate;
    private final RedisScript<Long> fixedBucketScript;
    private final RedisScript<Long> slidingWindowScript;

    public CustomRateLimiterGatewayFilterFactory(
            ReactiveStringRedisTemplate redisTemplate,
            RedisScript<Long> fixedBucketScript,
            RedisScript<Long> slidingWindowScript) {
        super(Config.class);
        this.redisTemplate = redisTemplate;
        this.fixedBucketScript = fixedBucketScript;
        this.slidingWindowScript = slidingWindowScript;
    }

    @Override
    public GatewayFilter apply(Config config) {
        config.validate();
        return (exchange, chain) -> {
            String clientIp = resolveClientIp(exchange);
            String routeId = exchange.getAttribute(
                    org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR) != null
                    ? ((org.springframework.cloud.gateway.route.Route) exchange.getAttribute(
                            org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR)).getId()
                    : "unknown";

            String key = buildKey(config.getType(), routeId, clientIp);

            return executeScript(config, key)
                    .doOnNext(val -> System.out.println("RateLimiter result: "+val))
                    .flatMap(allowed -> {
                        if (allowed == 1L) {
                            exchange.getResponse().getHeaders()
                                    .set(HEADER_LIMIT, String.valueOf(config.getCapacity()));
                            return chain.filter(exchange);
                        } else {
                            return reject(exchange, config);
                        }
                    });
        };
    }

    /**
     * Dispatches to the correct Lua script based on limiter type.
     */
    private Mono<Long> executeScript(Config config, String key) {
        return switch (config.getType()) {
            case "fixed" -> redisTemplate.execute(
                    fixedBucketScript,
                    Collections.singletonList(key),
                    String.valueOf(config.getCapacity()),
                    String.valueOf(config.getWindow())
            ).single();

            case "sliding" -> {
                long nowMs = Instant.now().toEpochMilli();
                String requestId = nowMs + ":" + UUID.randomUUID();
                yield redisTemplate.execute(
                        slidingWindowScript,
                        Collections.singletonList(key),
                        String.valueOf(config.getCapacity()),
                        String.valueOf(config.getWindow()),
                        String.valueOf(nowMs),
                        requestId
                ).single();
            }

            default -> Mono.error(new IllegalArgumentException(
                    "Unknown rate limiter type: " + config.getType()));
        };
    }

    /**
     * Respond with 429 Too Many Requests and a Retry-After header.
     */
    private Mono<Void> reject(ServerWebExchange exchange, Config config) {
        exchange.getResponse().setStatusCode(HttpStatus.TOO_MANY_REQUESTS);
        exchange.getResponse().getHeaders().set(HEADER_RETRY_AFTER, String.valueOf(config.getWindow()));
        exchange.getResponse().getHeaders().set(HEADER_REMAINING, "0");
        exchange.getResponse().getHeaders().set(HEADER_LIMIT, String.valueOf(config.getCapacity()));
        return exchange.getResponse().setComplete();
    }

    /**
     * Builds a Redis key scoped by algorithm type, route, and client IP.
     */
    private String buildKey(String type, String routeId, String clientIp) {
        return "rate_limit:" + type + ":" + routeId + ":" + clientIp;
    }

    /**
     * Resolves client IP from X-Forwarded-For (Kubernetes ingress) or remote address.
     */
    private String resolveClientIp(ServerWebExchange exchange) {
        String xff = exchange.getRequest().getHeaders().getFirst("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) {
            // First entry in comma-separated list is the original client
            return xff.split(",")[0].trim();
        }
        InetSocketAddress remoteAddress = exchange.getRequest().getRemoteAddress();
        if (remoteAddress != null) {
            InetAddress address = remoteAddress.getAddress();
            if (address != null) {
                return address.getHostAddress();
            }
        }
        return "unknown";
    }

    // ---- Configuration POJO ----

    public static class Config {

        /** Rate limiter algorithm: "fixed" or "sliding" */
        private String type;

        /** Maximum number of requests allowed within the window */
        private int capacity;

        /** Window duration in seconds */
        private int window;

        public String getType() {
            return type;
        }

        public void setType(String type) {
            this.type = type;
        }

        public int getCapacity() {
            return capacity;
        }

        public void setCapacity(int capacity) {
            this.capacity = capacity;
        }

        public int getWindow() {
            return window;
        }

        public void setWindow(int window) {
            this.window = window;
        }

        void validate() {
            if (type == null || (!type.equals("fixed") && !type.equals("sliding"))) {
                throw new IllegalArgumentException(
                        "Rate limiter type must be 'fixed' or 'sliding', got: " + type);
            }
            if (capacity <= 0) {
                throw new IllegalArgumentException(
                        "Capacity must be > 0, got: " + capacity);
            }
            if (window <= 0) {
                throw new IllegalArgumentException(
                        "Window must be > 0 seconds, got: " + window);
            }
        }
    }
}
