# Tomcat session filter

Java 11 sample for Tomcat 9. `SessionAuthFilter` is a `javax.servlet.Filter` (Servlet 4.0, not `jakarta.servlet`). It authenticates a request before the servlet runs.

This sample is separate from `StateFileProcessor` in the parent folder.

## What it checks

Every check below has to succeed. Any failure sends HTTP 401 with the body `Unauthorized` and does not call the rest of the filter chain. That response is the same for every failure, including a missing cookie, a missing or blank `tId`, and a stub that returns false.

1. The request has a cookie named `pSession`. The name is case-sensitive. The value must be present and not blank. The first cookie with that name is the one that is used.
2. `tId` is the last non-empty segment of the request URI. The query string is ignored. A missing or blank segment fails. The segment is percent-decoded as UTF-8, then surrounding whitespace is removed. `+` stays a plus sign. A bad `%` escape fails the same way as a missing segment.
3. `SessionTidValidator.matches` returns true for that cookie and `tId`.

The no-arg constructor uses `SessionTidValidatorStub`. Tomcat uses that constructor when the filter is declared in `web.xml`.

The filter does not read or wrap the request body. The servlet reads the original stream.

## Path examples

| Request URI | `tId` |
| --- | --- |
| `/some/get/1234` | `1234` |
| `/some/get/1234/` | `1234` |
| `/some/get/1234?x=1` | `1234` |
| `/` | rejected |

`/some/get/%20/` has a blank last segment and is rejected. A query such as `?tId=9999` is not used.

## Register in web.xml

`javax.servlet-api` is `provided`. Tomcat 9 supplies it. This sample has no other runtime dependency.

Add the filter classes to the webapp classpath, then copy this into `WEB-INF/web.xml`. The full example file is [web.xml](web.xml).

```xml
<filter>
  <filter-name>sessionAuthFilter</filter-name>
  <filter-class>com.example.sessionauth.SessionAuthFilter</filter-class>
</filter>
<filter-mapping>
  <filter-name>sessionAuthFilter</filter-name>
  <url-pattern>/*</url-pattern>
  <dispatcher>REQUEST</dispatcher>
</filter-mapping>
```

`/*` also rejects a path with no usable segment, such as `/`. Narrow `url-pattern` to the paths that end with `tId` when that is what you want.

## Stub

`SessionTidValidatorStub` returns false for a null, empty, or blank value. Any other pair returns true.

```java
// TODO: replace this stub with a real service call that checks whether pSession and tId match.
return true;
```

Replace that method with the real session lookup before relying on the filter for access control. Return false when the cookie and `tId` do not match. The filter does not tell the client which check failed. If the validator throws, the chain is not called and the exception is left for the container. It is not turned into 401.

The filter only calls the validator after both values are non-blank. A replacement must still be safe for concurrent requests, because Tomcat uses one filter instance for every request.

To supply your own validator from `web.xml`, subclass `SessionAuthFilter`, call `super(yourValidator)` from a public no-arg constructor, and register the subclass instead.

## Build

From this directory, with JDK 11 or newer:

```bash
mvn test
```

The compiler release is 11.
