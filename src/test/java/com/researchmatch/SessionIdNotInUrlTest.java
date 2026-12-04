package com.researchmatch;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.env.Environment;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #62: the first request used to be redirected with {@code ;jsessionid=...} in the URL, because Tomcat
 * rewrote the URL for a client that had no cookie yet. That leaks the session id into browser history,
 * {@code Referer} headers and proxy logs, and lets a visitor hand the app a chosen session id.
 *
 * <p>This needs a real servlet container: MockMvc does not perform URL rewriting, so it cannot see the bug.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionIdNotInUrlTest {

    @LocalServerPort
    private int port;

    @Autowired
    private Environment environment;

    @Test
    void sessionTrackingIsCookieOnly() {
        assertThat(environment.getProperty("server.servlet.session.tracking-modes", "")
                .toLowerCase()
                .replace(" ", ""))
                .as("URL rewriting must be switched off (issue #62)")
                .isEqualTo("cookie");
    }

    @Test
    void firstVisitRedirectDoesNotCarryTheSessionId() throws Exception {
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/"))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build();

        HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());

        assertThat(response.statusCode()).isBetween(300, 399);
        String location = response.headers().firstValue("Location").orElse("");
        assertThat(location)
                .as("the first redirect must not expose the session id (issue #62)")
                .doesNotContain(";jsessionid=")
                .doesNotContainIgnoringCase("jsessionid");
        // Cookies are the supported mechanism, and the server should set one on that same response.
        assertThat(response.headers().allValues("Set-Cookie"))
                .as("the redirect should establish the session with a cookie")
                .anyMatch(cookie -> cookie.contains("JSESSIONID"));
    }

    @Test
    void aClientWithoutCookiesStillReachesThePage() throws Exception {
        // URL rewriting must not be reintroduced as a workaround: the cookie alone has to work.
        HttpClient client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpResponse<Void> first = client.send(
                HttpRequest.newBuilder().uri(URI.create("http://localhost:" + port + "/")).timeout(Duration.ofSeconds(20)).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        String cookie = first.headers().firstValue("Set-Cookie").orElse("").split(";", 2)[0];
        assertThat(cookie).contains("JSESSIONID");

        HttpResponse<Void> second = client.send(
                HttpRequest.newBuilder()
                        .uri(URI.create("http://localhost:" + port + "/discover"))
                        .header("Cookie", cookie)
                        .timeout(Duration.ofSeconds(20))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.discarding());
        assertThat(second.statusCode()).isEqualTo(200);
        assertThat(second.headers().firstValue("Location").orElse("")).doesNotContain("jsessionid");
    }
}
