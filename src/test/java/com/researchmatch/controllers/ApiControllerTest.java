package com.researchmatch.controllers;

import com.researchmatch.config.DuplicateEntityException;
import com.researchmatch.config.InvalidRequestException;
import com.researchmatch.config.ResourceNotFoundException;
import com.researchmatch.models.Application;
import com.researchmatch.models.FacultyProfile;
import com.researchmatch.models.MatchResult;
import com.researchmatch.models.Opportunity;
import com.researchmatch.models.SkillEvidence;
import com.researchmatch.models.StudentProfile;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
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

class ApiControllerTest {

    private ResearchMatchFacade facade;
    private DemoRoleSession session;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        facade = mock(ResearchMatchFacade.class);
        session = mock(DemoRoleSession.class);
        // Issue #58: the apply/import endpoints are student-only; these tests exercise the student view.
        when(session.isStudentView()).thenReturn(true);
        mvc = MockMvcBuilders.standaloneSetup(new ApiController(facade, session)).build();
    }

    private StudentProfile student() {
        StudentProfile s = new StudentProfile();
        s.setId(7L);
        s.setEmail("ada@example.com");
        return s;
    }

    private FacultyProfile faculty() {
        FacultyProfile f = new FacultyProfile();
        f.setId(3L);
        return f;
    }

    // ---------------------------------------------------------------- session

    @Test
    void sessionReturnsRoleAndIds() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.STUDENT);
        when(session.currentStudent()).thenReturn(student());
        when(session.currentFaculty()).thenReturn(faculty());

        mvc.perform(get("/api/session"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("STUDENT"))
                .andExpect(jsonPath("$.studentId").value(7))
                .andExpect(jsonPath("$.facultyId").value(3));
    }

    @Test
    void sessionWithoutEntitiesHasNullIds() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentStudent()).thenReturn(null);
        when(session.currentFaculty()).thenReturn(null);

        mvc.perform(get("/api/session"))
                .andExpect(jsonPath("$.studentId").doesNotExist())
                .andExpect(jsonPath("$.facultyId").doesNotExist());
    }

    @Test
    void switchRoleUpdatesSession() throws Exception {
        mvc.perform(post("/api/session/role").param("role", "professor"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("PROFESSOR"));
        verify(session).setRole(DemoRoleSession.Role.PROFESSOR);
    }

    @Test
    void switchRoleRejectsUnknownRole() throws Exception {
        mvc.perform(post("/api/session/role").param("role", "wizard"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        mvc.perform(post("/api/session/role").param("role", " "))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        mvc.perform(post("/api/session/role"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400));
        org.mockito.Mockito.verifyNoInteractions(session);
    }

    // ---------------------------------------------------------------- discover + match

    @Test
    void discoverReturnsRankedItems() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        MatchResult match = new MatchResult(1L, 7L, 10L);
        match.setTotalScore(0.5);
        match.setEligible(true);
        when(facade.recommend(7L, null)).thenReturn(List.of(match));

        mvc.perform(get("/api/discover"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("balanced"))
                .andExpect(jsonPath("$.items[0].opportunityId").value(10))
                .andExpect(jsonPath("$.items[0].eligible").value(true));
    }

    @Test
    void discoverWithoutStudentIs404() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(get("/api/discover")).andExpect(status().isNotFound());
    }

    @Test
    void discoverWithBlankStrategyReportsBalanced() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommend(eq(7L), any())).thenReturn(List.of());
        mvc.perform(get("/api/discover").param("strategy", "  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("balanced"));
    }

    @Test
    void discoverWithNamedStrategyEchoesIt() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommend(7L, "skill-strict")).thenReturn(List.of());
        mvc.perform(get("/api/discover").param("strategy", "skill-strict"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.strategy").value("skill-strict"));
    }

    @Test
    void matchDelegates() throws Exception {
        MatchResult match = new MatchResult(1L, 7L, 10L);
        when(session.currentStudent()).thenReturn(student());
        when(facade.match(7L, 10L)).thenReturn(match);
        mvc.perform(get("/api/students/7/matches/10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.opportunityId").value(10));
    }

    // ---------------------------------------------------------------- applications

    @Test
    void applyCreatesApplication() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        Application app = new Application(1L, 7L, 10L);
        when(facade.submitApplication(7L, 10L, "hi")).thenReturn(app);

        mvc.perform(post("/api/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"opportunityId\":10,\"statement\":\"hi\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(1));
    }

    @Test
    void applyWithoutBodyOpportunityIdIsBadRequest() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/api/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statement\":\"hi\"}"))
                .andExpect(status().isBadRequest());
        verify(facade, never()).submitApplication(anyLong(), anyLong(), anyString());
    }

    @Test
    void applyWithoutStudentIsNotFound() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(post("/api/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"opportunityId\":10}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void applyWithNullBodyIsBadRequest() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/api/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("null"))
                .andExpect(status().isBadRequest());
        verify(facade, never()).submitApplication(anyLong(), anyLong(), anyString());
    }

    @Test
    void transitionWithNullActionNameIsBadRequest() throws Exception {
        // Omitting the required action parameter surfaces as a bad request (missing param / illegal arg).
        mvc.perform(post("/api/applications/1/transition"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void applicationsListDelegates() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.applicationsForStudent(7L)).thenReturn(List.of(new Application(1L, 7L, 10L)));
        mvc.perform(get("/api/students/7/applications"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(1));
    }

    @Test
    void transitionRoutesToFacade() throws Exception {
        Application app = new Application(1L, 7L, 10L);
        FacultyProfile faculty = new FacultyProfile();
        faculty.setId(3L);
        when(session.isStudentView()).thenReturn(false);
        when(session.currentFaculty()).thenReturn(faculty);
        when(facade.shortlist(1L, 3L)).thenReturn(app);
        when(facade.scheduleInterview(1L, 3L)).thenReturn(app);
        when(facade.accept(1L, 3L)).thenReturn(app);
        when(facade.reject(1L, 3L)).thenReturn(app);

        for (String action : List.of("shortlist", "interview", "accept", "reject")) {
            mvc.perform(post("/api/applications/1/transition").param("action", action))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void transitionFromAStudentSessionIsForbidden() throws Exception {
        // Hiring moves are professor-only: a student session supplies no actor and gets 403 (issue #38).
        when(session.isStudentView()).thenReturn(true);
        when(facade.accept(1L, null))
                .thenThrow(new com.researchmatch.config.AccessDeniedException("Only a professor"));

        mvc.perform(post("/api/applications/1/transition").param("action", "accept"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Only a professor"));

        verify(facade, never()).accept(eq(1L), eq(3L));
    }

    @Test
    void transitionUnknownActionIsBadRequest() throws Exception {
        mvc.perform(post("/api/applications/1/transition").param("action", "bogus"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transitionBlankActionHitsDefaultArm() throws Exception {
        mvc.perform(post("/api/applications/1/transition").param("action", "   "))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transitionNullActionDirectlyThrowsInvalidRequest() {
        ApiController controller = new ApiController(facade, session);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> controller.transition(1L, null))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void applyWithNullRequestDirectlyThrowsInvalidRequest() {
        when(session.currentStudent()).thenReturn(student());
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ApiController(facade, session).apply(null))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void createOpportunityWithNullRequestDirectlyThrowsInvalidRequest() {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty());
        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> new ApiController(facade, session).createOpportunity(null))
                .isInstanceOf(InvalidRequestException.class);
    }

    @Test
    void transitionIllegalStateIsBadRequest() throws Exception {
        when(session.isStudentView()).thenReturn(false);
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.shortlist(2L, 3L)).thenThrow(new com.researchmatch.config.IllegalStateTransitionException("no"));
        mvc.perform(post("/api/applications/2/transition").param("action", "shortlist"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("no"));
    }

    // ---------------------------------------------------------------- opportunities + faculty

    @Test
    void createOpportunityReturnsCreated() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity saved = new Opportunity(10L, 3L, "NLP", "d");
        when(facade.saveOpportunity(any(Opportunity.class))).thenReturn(saved);

        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"NLP\",\"requiredSkills\":[\"Java\",\"Python\"],"
                                + "\"hoursPerWeek\":8,\"maxApplicants\":3}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(10));
    }

    @Test
    void createOpportunityFromAStudentSessionIsForbidden() throws Exception {
        // Issue #57: publishing is a professor action. A STUDENT session used to get 201, attributed to the
        // seeded professor, because only currentFaculty() was consulted.
        when(session.getRole()).thenReturn(DemoRoleSession.Role.STUDENT);
        when(session.currentFaculty()).thenReturn(faculty());

        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Student-made opp\",\"requiredSkills\":[\"Rust\"],"
                                + "\"hoursPerWeek\":3,\"compensationType\":\"PAID\","
                                + "\"beginnerFriendly\":true,\"maxApplicants\":9}"))
                .andExpect(status().isForbidden());

        verify(facade, never()).saveOpportunity(any(Opportunity.class));
    }

    @Test
    void createOpportunityWithoutFacultyIs404() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(null);
        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"NLP\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void createOpportunityInvalidBuildIsBadRequest() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty());
        // Blank title -> OpportunityBuilder throws InvalidRequestException
        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"d\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createOpportunityWithNullBodyIsBadRequest() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty());
        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("null"))
                .andExpect(status().isBadRequest());
        verify(facade, never()).saveOpportunity(any());
    }

    @Test
    void applyWithExplicitNullOpportunityIdIsBadRequest() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/api/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"opportunityId\":null,\"statement\":\"x\"}"))
                .andExpect(status().isBadRequest());
        verify(facade, never()).submitApplication(anyLong(), anyLong(), anyString());
    }

    @Test
    void applyWithMalformedJsonBodyIsBadRequest() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/api/applications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"opportunityId\":"))
                .andExpect(status().isBadRequest());
        verify(facade, never()).submitApplication(anyLong(), anyLong(), anyString());
    }

    @Test
    void createOpportunityWithMalformedJsonBodyIsBadRequest() throws Exception {
        when(session.currentFaculty()).thenReturn(faculty());
        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{"))
                .andExpect(status().isBadRequest());
        verify(facade, never()).saveOpportunity(any());
    }

    @Test
    void matchWithNonNumericPathVariableIsBadRequest() throws Exception {
        mvc.perform(get("/api/students/abc/matches/10"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void transitionWithNonNumericIdIsBadRequest() throws Exception {
        mvc.perform(post("/api/applications/abc/transition").param("action", "shortlist"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void createOpportunityWithNullSkillListsIsAccepted() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity saved = new Opportunity(11L, 3L, "NLP", "d");
        when(facade.saveOpportunity(any(Opportunity.class))).thenReturn(saved);

        // requiredSkills / preferredSkills omitted -> null -> csv(null) yields empty lists.
        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"NLP\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(11));
    }

    @Test
    void opportunitiesAndCandidatesDelegate() throws Exception {
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(new Opportunity(10L, 3L, "t", "d")));
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty());
        StudentProfile optedIn = student();
        org.assertj.core.api.Assertions.assertThat(optedIn.isSearchableByFaculty()).isFalse();
        optedIn.setSearchableByFaculty(true);
        when(facade.discoverCandidates(3L)).thenReturn(List.of(optedIn));

        mvc.perform(get("/api/faculties/3/opportunities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(10));
        mvc.perform(get("/api/faculties/3/candidates"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(7));
    }

    @Test
    void candidatesRequireProfessorRoleAndMatchingFaculty() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.STUDENT, DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty(), null);
        mvc.perform(get("/api/faculties/3/candidates")).andExpect(status().isForbidden());
        mvc.perform(get("/api/faculties/4/candidates")).andExpect(status().isForbidden());
        mvc.perform(get("/api/faculties/3/candidates")).andExpect(status().isNotFound());
        org.mockito.Mockito.verifyNoInteractions(facade);
    }

    // ---------------------------------------------------------------- profile + import

    @Test
    void profileReturnsCurrentStudent() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(get("/api/profile"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(7));
    }

    @Test
    void profileWithoutStudentIs404() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(get("/api/profile")).andExpect(status().isNotFound());
    }

    @Test
    void importSkillsDelegates() throws Exception {
        StudentProfile owner = student();
        owner.setGithubUsername("octocat");
        when(session.currentStudent()).thenReturn(owner);
        when(facade.importSkills(7L, "github", "octocat"))
                .thenReturn(List.of(new SkillEvidence(1L, 7L, "Java", "r", "s")));
        mvc.perform(post("/api/profile/import").param("source", "github").param("handle", "octocat"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].skillName").value("Java"));
    }

    @Test
    void importSkillsWithoutStudentIs404() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(post("/api/profile/import").param("handle", "x"))
                .andExpect(status().isNotFound());
    }

    @Test
    void importSourcesReturnsList() throws Exception {
        when(facade.importSources()).thenReturn(List.of("github", "openalex"));
        mvc.perform(get("/api/import-sources"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0]").value("github"));
    }

    @Test
    void invalidRequestMapsToBadRequest() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommend(7L, null)).thenThrow(new InvalidRequestException("bad"));
        mvc.perform(get("/api/discover"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("bad"));
    }

    @Test
    void duplicateExceptionMapsToBadRequest() throws Exception {
        when(session.getRole()).thenReturn(DemoRoleSession.Role.PROFESSOR);
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.saveOpportunity(any())).thenThrow(new DuplicateEntityException("dup"));
        mvc.perform(post("/api/opportunities")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"NLP\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("dup"));
    }

    @Test
    void resourceNotFoundMapsTo404() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.match(7L, 2L)).thenThrow(new ResourceNotFoundException("nope"));
        mvc.perform(get("/api/students/7/matches/2"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("nope"));
    }
}
