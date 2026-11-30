# Tomcat session filter

Java 11 sample for Tomcat 9. `SessionAuthFilter` is a `javax.servlet.Filter` (Servlet 4.0, not `jakarta.servlet`). It authenticates a request before the servlet runs.

This sample is separate from `StateFileProcessor` in the parent folder.

## What it checks

Every check below has to succeed. Any failure sends HTTP 401 with the body `Unauthorized` and does not call the rest of the filter chain. That response is the same for every failure, including a missing cookie, a missing or empty `tId`, a body that is empty or not JSON, and a stub that returns false.

1. The request has a cookie named `pSession`. The name is case-sensitive. The value must be present and not blank. The first cookie with that name is the one that is used. A blank cookie is rejected before the body is read.
2. The body is JSON and contains a field named `tId` (exact case). The value may be a string or a number. A blank string fails. Objects and arrays are searched in document order. A string value that starts with `{` or `[` (after trimming) is parsed and searched again. A non-empty string stored directly in `tId` is the identifier, including when that string itself starts with `{`.
3. `SessionTidValidator.matches` returns true for that cookie and `tId`.

The no-arg constructor uses `SessionTidValidatorStub`. Tomcat uses that constructor when the filter is declared in `web.xml`.

## JSON shapes

Plain JSON. Field names and nesting can vary. `tId` is still required:

```json
{"order":{"name":"ada","tId":"1234"}}
```

```json
{"tId":1234}
```

The payload can also be a JSON string inside another field. The field does not have to be named `payload`:

```json
{"payload":"{\"tId\":\"1234\"}"}
```

```json
{"envelope":"{\"meta\":1,\"tId\":1234}"}
```

An empty `tId` fails even if another `tId` appears later in the document. Duplicate field names are rejected. The cached body is limited to 1 MiB, and the JSON walk stops after 32 levels. Both limits fail with the same 401.

Numbers are passed to the validator as plain decimal text (`1234`, `0`, `1.5`). Strings are trimmed. The servlet still sees the original body bytes.

## Register in web.xml

`javax.servlet-api` is `provided`. Tomcat 9 supplies it. The webapp also needs `jackson-databind` on its classpath (`WEB-INF/lib`). This sample uses 2.21.8, the same Jackson line as `aws-external-api`.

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

`/*` also rejects requests that have no JSON body, such as GET. Narrow `url-pattern` to the paths that post JSON.

The filter has to run before anything else reads the body. On success it passes a `CachedBodyHttpServletRequest` down the chain. The servlet can call `getInputStream()` or `getReader()`, including more than once, and both read the original bytes from the start. If the request did not set a character encoding, the wrapper sets UTF-8 before reading so the JSON parse and `getReader()` agree.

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
