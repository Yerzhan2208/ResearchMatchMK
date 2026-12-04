package com.researchmatch;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Issue #58: the professor view could write <em>as</em> the demo student - apply, edit the profile, import
 * skills - because only {@code GET /api/faculties/{id}/candidates} ever checked the session role.
 *
 * <p>Uses a real HTTP connection with a real cookie jar, so the session the assertions talk about is the same
 * object the running application uses. A mocked {@code DemoRoleSession} would never reproduce the state that
 * matters here: the role saying PROFESSOR while {@code currentStudent()} still resolves the demo student.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StudentEndpointsRequireStudentViewTest {

    @LocalServerPort
    private int port;

    private HttpClient client;

    @BeforeEach
    void switchToProfessorView() throws Exception {
        client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager())
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpResponse<String> roleSwitch = send(form("/switch-role", "role=PROFESSOR"));
        assertThat(roleSwitch.statusCode()).isBetween(300, 399);
        assertThat(session()).as("the switch must happen inside a live session").contains("\"role\":\"PROFESSOR\"");
    }

    private HttpRequest form(String path, String body) {
        return HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(String path) throws Exception {
        return send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(20))
                .GET()
                .build());
    }

    private String session() throws Exception {
        return get("/api/session").body();
    }

    private String profile() throws Exception {
        return get("/api/profile").body();
    }

    private String applicationsOfDemoStudent() throws Exception {
        return get("/api/students/1/applications").body();
    }

    @Test
    void professorViewCannotApplyAsTheStudent() throws Exception {
        String before = applicationsOfDemoStudent();

        HttpResponse<String> response = send(HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + "/api/applications"))
                .header("Content-Type", "application/json")
                .timeout(Duration.ofSeconds(20))
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"opportunityId\":2,\"statement\":\"prof apply\"}"))
                .build());

        assertThat(response.statusCode()).isEqualTo(403);
        assertThat(applicationsOfDemoStudent())
                .as("no application may be created from the professor view")
                .isEqualTo(before);
    }

    @Test
    void professorViewCannotEditTheStudentProfile() throws Exception {
        String before = profile();

        HttpResponse<String> response = send(form("/profile", "major=ChangedByProfessor"));
        assertThat(response.statusCode()).isBetween(300, 399);

        assertThat(profile()).as("the student profile must be untouched").isEqualTo(before);
    }

    @Test
    void professorViewCannotUseTheStudentImportForm() throws Exception {
        String before = profile();

        HttpResponse<String> response = send(form("/profile/import", "source=github"));
        assertThat(response.statusCode()).isBetween(300, 399);
        assertThat(response.headers().firstValue("Location").orElse(""))
                .as("the HTML import form must send the professor back")
                .contains("/professor");
        assertThat(profile()).as("the HTML import form must not write").isEqualTo(before);
    }

    @Test
    void professorViewStillCannotReadAnotherStudentsApplications() throws Exception {
        // Guard against "fixing" #58 by loosening the id check added in #39.
        assertThat(get("/api/students/2/applications").statusCode()).isEqualTo(403);
    }
}
