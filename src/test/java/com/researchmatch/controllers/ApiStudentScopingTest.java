package com.researchmatch.controllers;

import com.researchmatch.models.Application;
import com.researchmatch.models.MatchResult;
import com.researchmatch.models.SkillEvidence;
import com.researchmatch.models.StudentProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Regression tests for the student-scoping Criticals:
 *
 * <ul>
 *   <li><strong>#39</strong> - {@code GET /api/students/{id}/...} must only serve the session's own student.</li>
 *   <li><strong>#40</strong> - {@code POST /api/profile/import} must only import the handle saved on the profile.</li>
 * </ul>
 */
class ApiStudentScopingTest {

    private ResearchMatchFacade facade;
    private DemoRoleSession session;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        facade = mock(ResearchMatchFacade.class);
        session = mock(DemoRoleSession.class);
        // Issue #58: the import endpoint is student-only; these tests exercise the student view by default.
        when(session.isStudentView()).thenReturn(true);
        ApiController controller = new ApiController(facade, session);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    /** The session student: id 7, GitHub handle "octocat". */
    private StudentProfile me() {
        StudentProfile s = new StudentProfile();
        s.setId(7L);
        s.setName("Ada");
        s.setEmail("ada@example.com");
        s.setGithubUsername("octocat");
        return s;
    }

    // ---------------------------------------------------------------- #39: cross-student reads

    @Test
    void readingAnotherStudentsApplicationsIsForbidden() throws Exception {
        when(session.currentStudent()).thenReturn(me());

        mvc.perform(get("/api/students/8/applications"))
                .andExpect(status().isForbidden());

        verify(facade, never()).applicationsForStudent(anyLong());
    }

    @Test
    void readingAnotherStudentsMatchIsForbidden() throws Exception {
        when(session.currentStudent()).thenReturn(me());

        mvc.perform(get("/api/students/8/matches/10"))
                .andExpect(status().isForbidden());

        verify(facade, never()).match(anyLong(), anyLong());
    }

    @Test
    void readingOwnApplicationsDelegatesWithSessionId() throws Exception {
        when(session.currentStudent()).thenReturn(me());
        when(facade.applicationsForStudent(7L)).thenReturn(List.of(new Application(1L, 7L, 10L)));

        mvc.perform(get("/api/students/7/applications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1));

        verify(facade).applicationsForStudent(7L);
    }

    @Test
    void readingOwnMatchDelegatesWithSessionId() throws Exception {
        when(session.currentStudent()).thenReturn(me());
        when(facade.match(7L, 10L)).thenReturn(new MatchResult(1L, 7L, 10L));

        mvc.perform(get("/api/students/7/matches/10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.opportunityId").value(10));

        verify(facade).match(7L, 10L);
    }

    @Test
    void studentEndpointsWithoutASessionAreNotFound() throws Exception {
        when(session.currentStudent()).thenReturn(null);

        mvc.perform(get("/api/students/7/applications")).andExpect(status().isNotFound());
        mvc.perform(get("/api/students/7/matches/10")).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- #40: import handle scope

    @Test
    void importingAnotherStudentsHandleIsForbidden() throws Exception {
        when(session.currentStudent()).thenReturn(me());

        mvc.perform(post("/api/profile/import")
                        .param("source", "github")
                        .param("handle", "demo-arjun-patel"))
                .andExpect(status().isForbidden());

        verify(facade, never()).importSkills(anyLong(), anyString(), anyString());
    }

    @Test
    void importWithoutHandleUsesTheProfileHandle() throws Exception {
        when(session.currentStudent()).thenReturn(me());
        when(facade.importSkills(7L, "github", "octocat"))
                .thenReturn(List.of(new SkillEvidence(1L, 7L, "Java", "r", "s")));

        mvc.perform(post("/api/profile/import").param("source", "github"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].skillName").value("Java"));

        verify(facade).importSkills(eq(7L), eq("github"), eq("octocat"));
    }

    @Test
    void importWithOwnHandleIsToleratedAndNormalised() throws Exception {
        when(session.currentStudent()).thenReturn(me());
        when(facade.importSkills(7L, "github", "octocat"))
                .thenReturn(List.of(new SkillEvidence(1L, 7L, "Java", "r", "s")));

        mvc.perform(post("/api/profile/import")
                        .param("source", "github")
                        .param("handle", "  OCTOCAT  "))
                .andExpect(status().isOk());

        verify(facade).importSkills(eq(7L), eq("github"), eq("octocat"));
    }

    @Test
    void importWithoutAProfileHandleIsBadRequest() throws Exception {
        StudentProfile noHandle = me();
        noHandle.setGithubUsername(null);
        when(session.currentStudent()).thenReturn(noHandle);

        mvc.perform(post("/api/profile/import").param("source", "github"))
                .andExpect(status().isBadRequest());

        verify(facade, never()).importSkills(anyLong(), anyString(), anyString());
    }

    @Test
    void importForBlankProfileHandleIsBadRequest() throws Exception {
        StudentProfile blankHandle = me();
        blankHandle.setGithubUsername("   ");
        when(session.currentStudent()).thenReturn(blankHandle);

        mvc.perform(post("/api/profile/import")
                        .param("source", "github")
                        .param("handle", "someone-else"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/profile/import").param("source", "github"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void importWithoutAStudentIsNotFound() throws Exception {
        when(session.currentStudent()).thenReturn(null);

        mvc.perform(post("/api/profile/import").param("source", "github"))
                .andExpect(status().isNotFound());
    }

    @Test
    void blankHandleParameterStillUsesTheProfileHandle() throws Exception {
        when(session.currentStudent()).thenReturn(me());
        when(facade.importSkills(7L, "github", "octocat")).thenReturn(List.of());

        mvc.perform(post("/api/profile/import")
                        .param("source", "github")
                        .param("handle", "  "))
                .andExpect(status().isOk());

        verify(facade).importSkills(eq(7L), eq("github"), eq("octocat"));
    }
}
