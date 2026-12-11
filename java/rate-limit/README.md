# Request rate limit

Java 11 sample with two separate examples that limit `/api/xyz`:

- `RateLimitInterceptor`, a Spring MVC 5.3 `HandlerInterceptor`
- `RateLimitFilter`, a Tomcat 9 `javax.servlet.Filter` (Servlet 4.0, not `jakarta.servlet`)

This sample is separate from `StateFileProcessor` in the parent folder. Register one example. Each keeps its own map, so registering both counts every request twice.

## What it counts

Both examples store counters in a `ConcurrentHashMap` in the JVM that is handling the request. The key is `HttpServletRequest.getRemoteAddr()`. A null or empty address uses the key `unknown`.

The window is fixed. It starts when the first request for that key arrives and lasts `WINDOW_MS` (60000 milliseconds). It is not aligned to the wall clock. That key may pass `LIMIT` (60) requests in the window. The next request exceeds the limit. A request that arrives when the window start is at least 60000 milliseconds old starts a new window at count 1.

Paths covered by the same example share a counter. `/api/xyz` and `/api/xyz/child` from one address count together. Another address has its own window.

The counters live in JVM memory and are per server. They are not shared with another JVM, another process, or a process that starts again later. Two servers behind a load balancer each allow 60 requests.

These examples do not read `X-Forwarded-For`. That header is whatever the client sent until a trusted proxy has restored the client address onto the request. On Tomcat, `RemoteIpValve` does that, and `getRemoteAddr()` then returns the client. Until a valve has restored it, `getRemoteAddr()` is the proxy, and every caller shares one counter.

## Over the limit

The request that exceeds 60 is logged at warning through `java.util.logging`:

```
RATE_LIMIT key=203.0.113.5 path=/api/xyz
```

The response is HTTP 429 with `Retry-After: 60`. `preHandle` returns false, so the controller is not called. The filter does not call `chain.doFilter`. A response that is already committed is logged the same way, and the status is left unchanged.

## Expired windows

A window that is still open stays in the map, including its count. Entries whose window start is at least 60000 milliseconds old are removed, so an address that went quiet is not kept forever. Removing an entry does not change a window that is still inside its 60000 milliseconds. The next request after a window expires starts a new count even if eviction has not run yet.

`RateLimitInterceptor.evictExpired` is `@Scheduled(fixedDelay = 60000)` and deletes with `entrySet().removeIf`. `RateLimitConfiguration` is annotated with `@EnableScheduling`, which turns that method on.

`RateLimitFilter.init` starts one daemon thread (`ScheduledExecutorService.scheduleWithFixedDelay`, delay 60000 milliseconds) that uses the same `removeIf`. `destroy` shuts that thread down. If eviction throws, the failure is logged and the next run is still scheduled.

## Spring MVC

`RateLimitConfiguration` implements `WebMvcConfigurer` and registers the interceptor for:

- `/api/xyz`
- `/api/xyz/**`

Import that configuration from the existing MVC application. It defines the interceptor bean. There is no Spring Boot application in this sample. An application that already uses `@EnableScheduling` can import this class as well.

## Tomcat filter

`javax.servlet-api` is `provided`. Tomcat 9 supplies it. Spring MVC is on the compile classpath because of the interceptor. The filter itself uses the servlet API and the JDK.

Tomcat constructs `RateLimitFilter` with the no-arg constructor, then calls `init`. Copy the mappings in [web.xml](web.xml) into `WEB-INF/web.xml`. `/api/xyz` is the exact path. `/api/xyz/*` covers one segment under it. The filter limits every request the container dispatches to it.

```xml
<filter>
  <filter-name>rateLimitFilter</filter-name>
  <filter-class>com.example.ratelimit.RateLimitFilter</filter-class>
</filter>
<filter-mapping>
  <filter-name>rateLimitFilter</filter-name>
  <url-pattern>/api/xyz</url-pattern>
  <dispatcher>REQUEST</dispatcher>
</filter-mapping>
<filter-mapping>
  <filter-name>rateLimitFilter</filter-name>
  <url-pattern>/api/xyz/*</url-pattern>
  <dispatcher>REQUEST</dispatcher>
</filter-mapping>
```

## Build

From this directory, with JDK 11 or newer:

```bash
mvn test
```

The compiler release is 11. Spring MVC is 5.3.39.
