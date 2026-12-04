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
import com.researchmatch.repository.ApplicationRepository;
import com.researchmatch.repository.StudentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.view.InternalResourceViewResolver;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.model;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.view;

class WebControllerTest {

    private ResearchMatchFacade facade;
    private DemoRoleSession session;
    private ApplicationRepository applicationRepository;
    private StudentRepository studentRepository;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        facade = mock(ResearchMatchFacade.class);
        session = mock(DemoRoleSession.class);
        studentView();
        applicationRepository = mock(ApplicationRepository.class);
        studentRepository = mock(StudentRepository.class);
        WebController controller = new WebController(facade, session, applicationRepository, studentRepository);
        InternalResourceViewResolver resolver = new InternalResourceViewResolver();
        resolver.setPrefix("/templates/");
        resolver.setSuffix(".html");
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setViewResolvers(resolver)
                .setControllerAdvice(new MvcErrorAdvice())
                .build();
    }

    private StudentProfile student() {
        StudentProfile s = new StudentProfile();
        s.setId(7L);
        s.setEmail("ada@example.com");
        s.setName("Ada");
        return s;
    }

    private StudentProfile studentWithHandle(String handle) {
        StudentProfile s = student();
        s.setGithubUsername(handle);
        return s;
    }

    private FacultyProfile faculty() {
        FacultyProfile f = new FacultyProfile();
        f.setId(3L);
        f.setName("Dr. Lee");
        return f;
    }

    /** Sets the demo view for a test (issue #58: the controller now distinguishes the two views). */
    private void setView(boolean student) {
        when(session.isStudentView()).thenReturn(student);
        when(session.getRole()).thenReturn(student ? DemoRoleSession.Role.STUDENT : DemoRoleSession.Role.PROFESSOR);
    }

    private void studentView() {
        setView(true);
    }

    private void professorView() {
        setView(false);
    }

    // ---------------------------------------------------------------- landing + role switch

    @Test
    void homeRedirectsByRole() throws Exception {
        when(session.isStudentView()).thenReturn(true);
        mvc.perform(get("/")).andExpect(redirectedUrl("/discover"));

        when(session.isStudentView()).thenReturn(false);
        mvc.perform(get("/")).andExpect(redirectedUrl("/professor"));
    }

    @Test
    void switchRoleStudentAndProfessor() throws Exception {
        mvc.perform(post("/switch-role").param("role", "student"))
                .andExpect(redirectedUrl("/discover"))
                .andExpect(flash().attributeExists("infoMessage"));
        verify(session).setRole(DemoRoleSession.Role.STUDENT);

        mvc.perform(post("/switch-role").param("role", "PROFESSOR"))
                .andExpect(redirectedUrl("/professor"));
        verify(session).setRole(DemoRoleSession.Role.PROFESSOR);
    }

    @Test
    void switchRoleRejectsUnknownRole() throws Exception {
        mvc.perform(post("/switch-role").param("role", "wizard"))
                .andExpect(redirectedUrl("/"))
                .andExpect(flash().attributeExists("errorMessage"));
        verify(session, never()).setRole(any());
    }

    // ---------------------------------------------------------------- faculty switcher (issue #45)

    @Test
    void switchFacultySelectsItAndShowsTheProfessorView() throws Exception {
        mvc.perform(post("/switch-faculty").param("facultyId", "2"))
                .andExpect(redirectedUrl("/professor"))
                .andExpect(flash().attributeExists("infoMessage"));
        verify(session).selectFaculty(2L);
        // A faculty choice is meaningless in the student view, so it also switches the role.
        verify(session).setRole(DemoRoleSession.Role.PROFESSOR);
    }

    @Test
    void switchFacultyWithoutAnIdFallsBackToTheDefault() throws Exception {
        mvc.perform(post("/switch-faculty"))
                .andExpect(redirectedUrl("/professor"));
        verify(session).selectFaculty(null);
    }

    @Test
    void switchFacultyWithAnUnknownIdIsAnErrorNotA500() throws Exception {
        org.mockito.Mockito.doThrow(new ResourceNotFoundException("No faculty with id 404"))
                .when(session).selectFaculty(404L);

        mvc.perform(post("/switch-faculty").param("facultyId", "404"))
                .andExpect(status().is3xxRedirection())
                .andExpect(flash().attributeExists("errorMessage"));
        verify(session, never()).setRole(any());
    }

    @Test
    void commonAttributesExposeEveryFacultyForTheSwitcher() {
        WebController controller = new WebController(facade, session, applicationRepository, studentRepository);
        org.springframework.ui.ExtendedModelMap model = new org.springframework.ui.ExtendedModelMap();
        FacultyProfile one = new FacultyProfile();
        one.setId(1L);
        when(session.isStudentView()).thenReturn(false);
        when(session.availableFaculties()).thenReturn(java.util.List.of(one));
        when(session.currentFaculty()).thenReturn(one);

        controller.professor(null, model);

        assertThat(model.get("faculties")).isEqualTo(java.util.List.of(one));
        assertThat(model.get("currentFaculty")).isSameAs(one);
    }

    // ---------------------------------------------------------------- discover

    @Test
    void discoverShowsIneligibleOpportunityWithItsReason() throws Exception {
        // Regression: an ineligible opportunity used to vanish from the feed entirely, so publishing one
        // looked like a silent failure. It must appear, marked ineligible, with the reason.
        when(session.currentStudent()).thenReturn(student());
        MatchResult rejected = new MatchResult(2L, 7L, 9L);
        rejected.setEligible(false);
        rejected.setTotalScore(0.0);
        rejected.setExplanationSummary("Student has none of the required skills: [rust]");
        when(facade.recommendIncludingIneligible(7L, null)).thenReturn(List.of(rejected));
        Opportunity opp = new Opportunity(9L, 3L, "Rust systems research", "d");
        when(facade.getOpportunity(9L)).thenReturn(opp);
        when(facade.applicationsForStudent(7L)).thenReturn(List.of());

        MvcResult result = mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andReturn();

        @SuppressWarnings("unchecked")
        List<OpportunityMatchView> feed =
                (List<OpportunityMatchView>) result.getModelAndView().getModel().get("feed");
        assertThat(feed).hasSize(1);
        assertThat(feed.get(0).match().isEligible()).isFalse();
        assertThat(feed.get(0).match().getExplanationSummary()).contains("rust");
    }

    @Test
    void discoverRendersFeedWithRankedResults() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(session.currentFaculty()).thenReturn(faculty());
        MatchResult match = new MatchResult(1L, 7L, 10L);
        match.setTotalScore(0.8);
        match.setEligible(true);
        when(facade.recommendIncludingIneligible(7L, "balanced")).thenReturn(List.of(match));
        Opportunity op = new Opportunity(10L, 3L, "NLP", "desc");
        when(facade.getOpportunity(10L)).thenReturn(op);
        when(facade.applicationsForStudent(7L)).thenReturn(List.of());

        mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andExpect(view().name("discover"))
                .andExpect(model().attribute("strategy", "balanced"))
                .andExpect(model().attribute("strategies", WebController.STRATEGIES))
                .andExpect(model().attributeExists("feed", "applications"));
    }

    @Test
    void discoverFallsBackToBalancedForUnknownStrategy() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(7L, "balanced")).thenReturn(List.of());

        mvc.perform(get("/discover").param("strategy", "nonsense"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("strategy", "balanced"));
    }

    @Test
    void discoverUsesRequestedStrategyAndSkipsMissingOpportunity() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        MatchResult match = new MatchResult(1L, 7L, 99L);
        when(facade.recommendIncludingIneligible(7L, "skill-strict")).thenReturn(List.of(match));
        when(facade.getOpportunity(99L)).thenThrow(new ResourceNotFoundException("gone"));

        mvc.perform(get("/discover").param("strategy", "skill-strict"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("strategy", "skill-strict"))
                .andExpect(model().attribute("feed", List.of()));
    }

    @Test
    void discoverUnexpectedRuntimeErrorIsNotSwallowed() throws Exception {
        // Issue #65: the old UnsupportedOperationException catch here papered over a programmer error as an
        // empty feed. Nothing throws it any more, so an unexpected error must surface as a real error page.
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(anyLong(), any())).thenThrow(new IllegalStateException("boom"));

        mvc.perform(get("/discover"))
                .andExpect(result -> assertThat(result.getResolvedException())
                        .as("an unexpected error must not be swallowed into a friendly feed (issue #65)")
                        .isInstanceOf(IllegalStateException.class));
    }

    @Test
    void discoverWithoutStudentShowsError() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("feedError", "No demo student is available."));
    }

    @Test
    void discoverSkipsMatchWithNullOpportunityId() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        MatchResult match = new MatchResult(1L, 7L, null);
        when(facade.recommendIncludingIneligible(7L, "balanced")).thenReturn(List.of(match));

        mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("feed", List.of()));
    }

    // ---------------------------------------------------------------- apply

    @Test
    void applySubmitsSuccessfully() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/apply").param("opportunityId", "10").param("statement", "I am keen"))
                .andExpect(redirectedUrl("/discover"))
                .andExpect(flash().attributeExists("successMessage"));
        verify(facade).submitApplication(7L, 10L, "I am keen");
    }

    @Test
    void applyValidatesInputs() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/apply").param("statement", "x"))
                .andExpect(flash().attributeExists("errorMessage"));

        mvc.perform(post("/apply").param("opportunityId", "10"))
                .andExpect(flash().attributeExists("errorMessage"));

        mvc.perform(post("/apply").param("opportunityId", "10").param("statement", "   "))
                .andExpect(flash().attributeExists("errorMessage"));

        mvc.perform(post("/apply").param("opportunityId", "10").param("statement", "a".repeat(4001)))
                .andExpect(flash().attributeExists("errorMessage"));

        verify(facade, never()).submitApplication(anyLong(), anyLong(), anyString());
    }

    @Test
    void applyWithoutStudentShowsError() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(post("/apply").param("opportunityId", "10").param("statement", "x"))
                .andExpect(flash().attributeExists("errorMessage"));
    }

    @Test
    void applyTranslatesFacadeException() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.submitApplication(7L, 10L, "hi")).thenThrow(new InvalidRequestException("already applied"));
        mvc.perform(post("/apply").param("opportunityId", "10").param("statement", "hi"))
                .andExpect(flash().attribute("errorMessage", "already applied"));
    }

    // ---------------------------------------------------------------- profile

    @Test
    void profileRendersEvidenceAndSources() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.evidenceFor(7L)).thenReturn(List.of(new SkillEvidence(1L, 7L, "Java", "r", "s")));
        when(facade.importSources()).thenReturn(List.of("github", "openalex"));

        mvc.perform(get("/profile"))
                .andExpect(status().isOk())
                .andExpect(view().name("profile"))
                .andExpect(model().attributeExists("evidence", "importSources"));
    }

    @Test
    void profileWithoutStudentUsesEmptyEvidence() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        when(facade.importSources()).thenReturn(List.of("github"));

        mvc.perform(get("/profile"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("evidence", List.of()));
    }

    @Test
    void saveProfileValidatesAndDelegates() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/profile")
                        .param("name", "Ada")
                        .param("email", "ada@example.com")
                        .param("major", "CS")
                        .param("academicYear", "3")
                        .param("hoursPerWeek", "10")
                        .param("interests", "NLP, AI")
                        .param("claimedSkills", "Java")
                        .param("searchableByFaculty", "true"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("successMessage"));
        verify(facade).updateStudentProfile(eq(7L), any());
    }

    @Test
    void saveProfileTranslatesException() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        org.mockito.Mockito.doThrow(new DuplicateEntityException("dup"))
                .when(facade).updateStudentProfile(eq(7L), any());
        mvc.perform(post("/profile").param("name", "Ada").param("email", "ada@example.com"))
                .andExpect(flash().attribute("errorMessage",
                        "That e-mail is already registered to another student."));
    }

    @Test
    void saveProfileWithoutStudentShowsError() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(post("/profile").param("name", "Ada"))
                .andExpect(flash().attributeExists("errorMessage"));
        verify(facade, never()).updateStudentProfile(any(), any());
    }

    @Test
    void importSkillsUsesTheStudentsOwnHandleNotAPostedOne() throws Exception {
        when(session.currentStudent()).thenReturn(studentWithHandle("demo-mei-ling-ho"));

        when(facade.importSkills(7L, "github", "demo-mei-ling-ho")).thenReturn(List.of());
        mvc.perform(post("/profile/import").param("source", "github"))
                .andExpect(flash().attributeExists("infoMessage"));

        when(facade.importSkills(7L, "github", "demo-mei-ling-ho"))
                .thenReturn(List.of(new SkillEvidence(1L, 7L, "Java", "r", "s")));
        mvc.perform(post("/profile/import").param("source", "github"))
                .andExpect(flash().attributeExists("successMessage"));

        when(facade.importSkills(7L, "bad", "demo-mei-ling-ho"))
                .thenThrow(new InvalidRequestException("Unknown import source"));
        mvc.perform(post("/profile/import").param("source", "bad"))
                .andExpect(flash().attribute("errorMessage", "Unknown import source"));
    }

    @Test
    void importSkillsIgnoresAHandleSubmittedInTheForm() throws Exception {
        // The handle field is gone from the UI; a posted one must not be able to override the student's own.
        when(session.currentStudent()).thenReturn(studentWithHandle("demo-mei-ling-ho"));
        when(facade.importSkills(7L, "github", "demo-mei-ling-ho")).thenReturn(List.of());

        mvc.perform(post("/profile/import").param("source", "github").param("handle", "someone-else"))
                .andExpect(flash().attributeExists("infoMessage"));

        verify(facade).importSkills(7L, "github", "demo-mei-ling-ho");
        verify(facade, never()).importSkills(7L, "github", "someone-else");
    }

    @Test
    void importSkillsWithoutAStoredHandleShowsInfo() throws Exception {
        when(session.currentStudent()).thenReturn(student());

        mvc.perform(post("/profile/import").param("source", "github"))
                .andExpect(flash().attributeExists("infoMessage"));

        verify(facade, never()).importSkills(any(), any(), any());
    }

    @Test
    void importSkillsWithoutStudentShowsError() throws Exception {
        when(session.currentStudent()).thenReturn(null);
        mvc.perform(post("/profile/import").param("source", "github"))
                .andExpect(flash().attributeExists("errorMessage"));
    }

    // ---------------------------------------------------------------- professor

    @Test
    void professorRendersBoardAndCandidates() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity op = new Opportunity(10L, 3L, "NLP", "d");
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(op));
        when(facade.discoverCandidates(3L)).thenReturn(List.of(student()));
        Application app = new Application(1L, 7L, 10L);
        app.setStatus(Application.Status.NEW);
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(List.of(app));

        mvc.perform(get("/professor"))
                .andExpect(status().isOk())
                .andExpect(view().name("professor"))
                .andExpect(model().attributeExists("opportunities", "candidates", "board", "compensationTypes"));
    }

    @Test
    void professorWithoutFacultyHasEmptyData() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(null);
        mvc.perform(get("/professor"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("opportunities", List.of()))
                .andExpect(model().attribute("candidates", List.of()));
    }

    @Test
    void professorSurfacesCandidateError() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        when(facade.discoverCandidates(3L)).thenThrow(new ResourceNotFoundException("nope"));

        mvc.perform(get("/professor"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("candidateError", "nope"));
    }

    @Test
    void professorBoardSkipsNullsAndGroups() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity op = new Opportunity(10L, 3L, "NLP", "d");
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(op));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        Application shortlisted = new Application(1L, 7L, 10L);
        shortlisted.setStatus(Application.Status.SHORTLISTED);
        when(applicationRepository.findByOpportunityId(10L))
                .thenReturn(java.util.Arrays.asList(null, shortlisted));

        mvc.perform(get("/professor"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("board"));
    }

    @Test
    void professorBoardHandlesNullApplications() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity op = new Opportunity(10L, 3L, "NLP", "d");
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(op));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(null);

        mvc.perform(get("/professor")).andExpect(status().isOk());
    }

    @Test
    void professorBoardCarriesStudentNameAndStatement() throws Exception {
        professorView();
        // The board used to print "Student <id>" and dropped the statement entirely, so a professor could
        // review an application knowing neither who applied nor what they wrote.
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity op = new Opportunity(10L, 3L, "NLP Research Assistant", "d");
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(op));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());

        Application app = new Application(1L, 7L, 10L);
        app.setStatus(Application.Status.NEW);
        app.setStatement("I built a tokeniser and would love to join.");
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(List.of(app));
        when(facade.findStudent(7L)).thenReturn(java.util.Optional.of(student()));

        MvcResult result = mvc.perform(get("/professor")).andExpect(status().isOk()).andReturn();

        @SuppressWarnings("unchecked")
        Map<String, List<BoardCardView>> board =
                (Map<String, List<BoardCardView>>) result.getModelAndView().getModel().get("board");
        assertThat(board.get("NEW")).hasSize(1);
        BoardCardView card = board.get("NEW").get(0);
        assertThat(card.application().getStatement()).isEqualTo("I built a tokeniser and would love to join.");
        assertThat(card.studentName()).isEqualTo("Ada");
        assertThat(card.opportunityTitle()).isEqualTo("NLP Research Assistant");
    }

    @Test
    void boardCardFallsBackToNullNameAndTitleWhenUnresolved() throws Exception {
        professorView();
        // A board card whose student/opportunity cannot be resolved keeps null name/title; the template
        // then falls back to the ids, so a dangling row is still identifiable instead of blanking out.
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity untitled = new Opportunity(10L, 3L, "   ", "d");
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(untitled));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        when(facade.findStudent(7L)).thenReturn(java.util.Optional.empty());
        Application app = new Application(1L, 7L, 10L);
        app.setStatus(Application.Status.NEW);
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(List.of(app));

        MvcResult result = mvc.perform(get("/professor")).andExpect(status().isOk()).andReturn();

        @SuppressWarnings("unchecked")
        List<BoardCardView> newColumn =
                ((Map<String, List<BoardCardView>>) result.getModelAndView().getModel().get("board")).get("NEW");
        assertThat(newColumn).hasSize(1);
        assertThat(newColumn.get(0).studentName()).isNull();
        assertThat(newColumn.get(0).opportunityTitle()).isNull();
    }

    @Test
    void professorBoardHandlesNullStudentIdWithoutLeakingRepositoryLookup() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity op = new Opportunity(10L, 3L, "NLP", "d");
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(op));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        Application orphan = new Application(1L, null, 10L);
        orphan.setStatus(Application.Status.NEW);
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(List.of(orphan));

        mvc.perform(get("/professor")).andExpect(status().isOk());
        // Names are resolved via the facade, never by the controller hitting StudentRepository directly.
        verify(studentRepository, never()).findById(any());
    }

    @Test
    void createOpportunityDelegates() throws Exception {
        when(session.currentFaculty()).thenReturn(faculty());
        mvc.perform(post("/opportunities")
                        .param("title", "NLP")
                        .param("description", "d")
                        .param("requiredSkills", "Java, Python")
                        .param("preferredSkills", "NLP")
                        .param("hoursPerWeek", "8")
                        .param("compensationType", "CREDIT")
                        .param("beginnerFriendly", "true")
                        .param("maxApplicants", "3"))
                .andExpect(redirectedUrl("/professor"))
                .andExpect(flash().attributeExists("successMessage"));
        verify(facade).saveOpportunity(any(Opportunity.class));
    }

    @Test
    void createOpportunityTranslatesBuildError() throws Exception {
        when(session.currentFaculty()).thenReturn(faculty());
        // Missing title -> OpportunityBuilder throws InvalidRequestException
        mvc.perform(post("/opportunities").param("description", "d"))
                .andExpect(redirectedUrl("/professor"))
                .andExpect(flash().attributeExists("errorMessage"));
        verify(facade, never()).saveOpportunity(any());
    }

    @Test
    void createOpportunityWithoutFacultyShowsError() throws Exception {
        when(session.currentFaculty()).thenReturn(null);
        mvc.perform(post("/opportunities").param("title", "x"))
                .andExpect(flash().attributeExists("errorMessage"));
    }

    @Test
    void transitionRoutesToFacade() throws Exception {
        Application app = new Application(1L, 7L, 10L);
        when(session.isStudentView()).thenReturn(false);
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.shortlist(1L, 3L)).thenReturn(app);
        when(facade.scheduleInterview(1L, 3L)).thenReturn(app);
        when(facade.accept(1L, 3L)).thenReturn(app);
        when(facade.reject(1L, 3L)).thenReturn(app);

        for (String action : List.of("shortlist", "interview", "accept", "reject")) {
            mvc.perform(post("/applications/1/transition").param("action", action))
                    .andExpect(redirectedUrl("/professor"))
                    .andExpect(flash().attributeExists("successMessage"));
        }
    }

    @Test
    void transitionFromStudentViewPassesNoFacultyAndSurfacesTheDenial() throws Exception {
        // A student session has no faculty to act with: the facade is asked with a null actor and denies (issue #38).
        when(session.isStudentView()).thenReturn(true);
        when(facade.shortlist(1L, null)).thenThrow(new com.researchmatch.config.AccessDeniedException("denied"));

        mvc.perform(post("/applications/1/transition").param("action", "shortlist"))
                .andExpect(redirectedUrl("/professor"))
                .andExpect(flash().attribute("errorMessage", "denied"));

        verify(facade, never()).shortlist(eq(1L), eq(3L));
    }

    @Test
    void transitionWithoutFacultyInProfessorViewPassesNullActor() throws Exception {
        when(session.isStudentView()).thenReturn(false);
        when(session.currentFaculty()).thenReturn(null);
        Application app = new Application(1L, 7L, 10L);
        when(facade.reject(1L, null)).thenReturn(app);

        mvc.perform(post("/applications/1/transition").param("action", "reject"))
                .andExpect(flash().attributeExists("successMessage"));
    }

    @Test
    void transitionRejectsUnknownActionAndTranslatesErrors() throws Exception {
        mvc.perform(post("/applications/1/transition").param("action", "bogus"))
                .andExpect(flash().attributeExists("errorMessage"));

        when(session.isStudentView()).thenReturn(false);
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.shortlist(2L, 3L)).thenThrow(new com.researchmatch.config.IllegalStateTransitionException("no"));
        mvc.perform(post("/applications/2/transition").param("action", "shortlist"))
                .andExpect(flash().attribute("errorMessage", "no"));
    }

    @Test
    void switchRoleToleratesNullRoleDirectly() {
        WebController controller = new WebController(facade, session, applicationRepository, studentRepository);
        org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap attrs =
                new org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap();
        String view = controller.switchRole(null, attrs);
        assertThat(view).isEqualTo("redirect:/");
        assertThat(attrs.getFlashAttributes()).containsKey("errorMessage");
        org.mockito.Mockito.verify(session, never()).setRole(any());
    }

    @Test
    void discoverAddsFeedEntryWhenOpportunityExists() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        MatchResult match = new MatchResult(1L, 7L, 10L);
        when(facade.recommendIncludingIneligible(eq(7L), any())).thenReturn(List.of(match));
        when(facade.getOpportunity(10L)).thenReturn(new Opportunity(10L, 3L, "NLP", "d"));
        when(facade.applicationsForStudent(7L)).thenReturn(List.of());

        org.springframework.test.web.servlet.MvcResult result = mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andReturn();
        @SuppressWarnings("unchecked")
        List<OpportunityMatchView> feed =
                (List<OpportunityMatchView>) result.getModelAndView().getModel().get("feed");
        assertThat(feed).hasSize(1);
    }

    @Test
    void discoverSurfacesResearchMatchExceptionFromRecommend() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(anyLong(), any())).thenThrow(new InvalidRequestException("bad strategy"));

        mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andExpect(model().attribute("feedError", "bad strategy"));
    }

    @Test
    void transitionToleratesNullActionDirectly() {
        WebController controller = new WebController(facade, session, applicationRepository, studentRepository);
        org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap attrs =
                new org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap();
        String view = controller.transitionApplication(1L, null, attrs);
        assertThat(view).isEqualTo("redirect:/professor");
        assertThat(attrs.getFlashAttributes()).containsKey("errorMessage");
        org.mockito.Mockito.verify(facade, never()).shortlist(org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong());
    }

    @Test
    void discoverTreatsBlankStrategyAsBalanced() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(anyLong(), any())).thenReturn(List.of());

        mvc.perform(get("/discover").param("strategy", "   "))
                .andExpect(status().isOk())
                .andExpect(model().attribute("strategy", "balanced"));
    }

    @Test
    void professorHandlesNullOpportunitiesList() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(null);
        when(facade.discoverCandidates(3L)).thenReturn(List.of());

        mvc.perform(get("/professor"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("board"));
    }

    @Test
    void professorBoardSkipsNullAndIdlessOpportunities() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity valid = new Opportunity(10L, 3L, "NLP", "d");
        Opportunity noId = new Opportunity();
        when(facade.opportunitiesForFaculty(3L)).thenReturn(java.util.Arrays.asList(null, noId, valid));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(List.of());

        mvc.perform(get("/professor")).andExpect(status().isOk());
    }

    @Test
    void professorBoardSkipsApplicationWithNullStatus() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        Opportunity op = new Opportunity(10L, 3L, "NLP", "d");
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(op));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        Application nullStatus = new Application(1L, 7L, 10L);
        nullStatus.setStatus(null);
        Application valid = new Application(2L, 8L, 10L);
        valid.setStatus(Application.Status.NEW);
        when(applicationRepository.findByOpportunityId(10L))
                .thenReturn(java.util.Arrays.asList(nullStatus, valid));

        mvc.perform(get("/professor"))
                .andExpect(status().isOk())
                .andExpect(model().attributeExists("board"));
    }

    @Test
    void splitCsvDropsBlankAndEmptyTokensViaProfile() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/profile")
                        .param("name", "Ada")
                        .param("email", "ada@example.com")
                        .param("interests", "   ")
                        .param("claimedSkills", "Java, ,Python"))
                .andExpect(redirectedUrl("/profile"));

        org.mockito.ArgumentCaptor<java.util.function.Consumer<StudentProfile>> captor =
                org.mockito.ArgumentCaptor.captor();
        verify(facade).updateStudentProfile(eq(7L), captor.capture());
        StudentProfile saved = student();
        captor.getValue().accept(saved);
        assertThat(saved.getInterests()).isEmpty();
        assertThat(saved.getClaimedSkills()).containsExactly("Java", "Python");
    }

    @Test
    void saveProfileDatabaseConstraintRaceIsAFormErrorNotA500() throws Exception {
        // The pre-save check cannot see a concurrent writer; the unique constraint still fires (issue #43).
        when(session.currentStudent()).thenReturn(student());
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement",
                        new RuntimeException("Unique index or primary key violation: "
                                + "\"PUBLIC.CONSTRAINT_INDEX_8 ON PUBLIC.STUDENT_PROFILES(EMAIL NULLS FIRST)\"")))
                .when(facade).updateStudentProfile(eq(7L), any());

        mvc.perform(post("/profile").param("email", "ada@example.com"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attribute("errorMessage",
                        "That e-mail is already registered to another student."));
    }

    @Test
    void saveProfileOtherConstraintFailureIsNotReportedAsADuplicateEmail() throws Exception {
        // Issue #59: a different constraint (here the NAME column length) must not claim the e-mail is taken.
        when(session.currentStudent()).thenReturn(student());
        org.mockito.Mockito.doThrow(new org.springframework.dao.DataIntegrityViolationException(
                        "could not execute statement",
                        new RuntimeException("Value too long for column \"NAME CHARACTER VARYING(255)\"")))
                .when(facade).updateStudentProfile(eq(7L), any());

        mvc.perform(post("/profile").param("name", "Ada"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attribute("errorMessage",
                        "The profile could not be saved: one of the values is too long or invalid."));
    }

    @Test
    void saveProfileTooLongNameIsRejectedBeforeTheFacade() throws Exception {
        // Issue #59: the form allows 120 characters; the server must not send 300 to the database at all.
        when(session.currentStudent()).thenReturn(student());
        mvc.perform(post("/profile").param("name", "X".repeat(ProfileValidation.MAX_TEXT_LENGTH + 1)))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attribute("errorMessage",
                        "That name is too long (at most " + ProfileValidation.MAX_TEXT_LENGTH + " characters)."));
        org.mockito.Mockito.verify(facade, org.mockito.Mockito.never()).updateStudentProfile(any(), any());
    }

    @Test
    void saveProfileNeverCallsTheFacadeForAMalformedEmail() throws Exception {
        when(session.currentStudent()).thenReturn(student());

        mvc.perform(post("/profile").param("email", "nope"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("errorMessage"));

        org.mockito.Mockito.verify(facade, org.mockito.Mockito.never())
                .updateStudentProfile(org.mockito.ArgumentMatchers.anyLong(), any());
    }

    @Test
    void transitionWithNonNumericIdIsClientError() throws Exception {
        mvc.perform(post("/applications/abc/transition").param("action", "shortlist"))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- error advice

    @Test
    void profileSurfacesUnexpectedFacadeFailureAs500() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.evidenceFor(7L)).thenThrow(new RuntimeException("boom"));

        mvc.perform(get("/profile"))
                .andExpect(status().isInternalServerError())
                .andExpect(view().name("error"))
                .andExpect(model().attribute("status", 500))
                .andExpect(model().attribute("message", "An unexpected error occurred."));
    }

    @Test
    void discoverSurfacesApplicationsLookupFailureAs500() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(eq(7L), any())).thenReturn(List.of());
        when(facade.applicationsForStudent(7L)).thenThrow(new RuntimeException("db down"));

        mvc.perform(get("/discover"))
                .andExpect(status().isInternalServerError())
                .andExpect(view().name("error"));
    }

    @Test
    void professorSurfacesOpportunitiesLookupFailureAs500() throws Exception {
        professorView();
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenThrow(new RuntimeException("boom"));

        mvc.perform(get("/professor"))
                .andExpect(status().isInternalServerError())
                .andExpect(view().name("error"));
    }

    @Test
    void profileDomainExceptionRenders404() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.evidenceFor(7L)).thenReturn(List.of());
        when(facade.importSources()).thenThrow(new ResourceNotFoundException("nope"));

        mvc.perform(get("/profile"))
                .andExpect(status().isNotFound())
                .andExpect(view().name("error"))
                .andExpect(model().attribute("status", 404))
                .andExpect(model().attribute("message", "nope"));
    }

    @Test
    void profileInvalidRequestRenders400() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.evidenceFor(7L)).thenReturn(List.of());
        when(facade.importSources()).thenThrow(new InvalidRequestException("bad"));

        mvc.perform(get("/profile"))
                .andExpect(status().isBadRequest())
                .andExpect(view().name("error"))
                .andExpect(model().attribute("message", "bad"));
    }

    // ---------------------------------------------------------------- stage 4: UI polish

    private Application appForOpp10() {
        Application a = new Application(1L, 7L, 10L);
        a.setStatus(Application.Status.NEW);
        return a;
    }

    @Test
    void discoverExposesAppliedOpportunityIds() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(anyLong(), any())).thenReturn(List.of());
        when(facade.applicationsForStudent(7L)).thenReturn(List.of(appForOpp10()));
        when(facade.getOpportunity(10L)).thenReturn(new Opportunity(10L, 3L, "NLP", "d"));

        org.springframework.test.web.servlet.MvcResult result = mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andReturn();
        @SuppressWarnings("unchecked")
        java.util.Set<Long> ids =
                (java.util.Set<Long>) result.getModelAndView().getModel().get("appliedOpportunityIds");
        assertThat(ids).contains(10L);
        assertThat(result.getModelAndView().getModel().get("applications")).isNotNull();
    }

    @Test
    void discoverApplicationViewsPairTitle() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(anyLong(), any())).thenReturn(List.of());
        when(facade.applicationsForStudent(7L)).thenReturn(List.of(appForOpp10()));
        when(facade.getOpportunity(10L)).thenReturn(new Opportunity(10L, 3L, "NLP", "d"));

        org.springframework.test.web.servlet.MvcResult result = mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andReturn();
        @SuppressWarnings("unchecked")
        List<ApplicationView> views =
                (List<ApplicationView>) result.getModelAndView().getModel().get("applications");
        assertThat(views).hasSize(1);
        assertThat(views.get(0).opportunityTitle()).isEqualTo("NLP");
    }

    @Test
    void discoverApplicationViewsFallbackTitleNull() throws Exception {
        when(session.currentStudent()).thenReturn(student());
        when(facade.recommendIncludingIneligible(anyLong(), any())).thenReturn(List.of());
        when(facade.applicationsForStudent(7L)).thenReturn(List.of(appForOpp10()));
        when(facade.getOpportunity(10L)).thenThrow(new ResourceNotFoundException("gone"));

        org.springframework.test.web.servlet.MvcResult result = mvc.perform(get("/discover"))
                .andExpect(status().isOk())
                .andReturn();
        @SuppressWarnings("unchecked")
        List<ApplicationView> views =
                (List<ApplicationView>) result.getModelAndView().getModel().get("applications");
        assertThat(views).hasSize(1);
        assertThat(views.get(0).opportunityTitle()).isNull();
    }

    @Test
    void professorFilterParamNarrowsCandidates() throws Exception {
        professorView();
        StudentProfile ada = student();
        StudentProfile bob = new StudentProfile();
        bob.setId(8L);
        bob.setName("Bob");
        bob.setClaimedSkills(java.util.Set.of("Rust"));
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        when(facade.discoverCandidates(3L)).thenReturn(List.of(ada, bob));

        org.springframework.test.web.servlet.MvcResult result =
                mvc.perform(get("/professor").param("q", "ada"))
                        .andExpect(status().isOk())
                        .andReturn();
        @SuppressWarnings("unchecked")
        List<StudentProfile> candidates =
                (List<StudentProfile>) result.getModelAndView().getModel().get("candidates");
        assertThat(candidates).hasSize(1);
        assertThat(candidates.get(0).getName()).isEqualTo("Ada");
        assertThat(result.getModelAndView().getModel().get("candidateQuery")).isEqualTo("ada");
    }

    @Test
    void professorBlankQueryReturnsAllCandidates() throws Exception {
        professorView();
        StudentProfile ada = student();
        StudentProfile bob = new StudentProfile();
        bob.setId(8L);
        bob.setName("Bob");
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        when(facade.discoverCandidates(3L)).thenReturn(List.of(ada, bob));

        org.springframework.test.web.servlet.MvcResult result = mvc.perform(get("/professor"))
                .andExpect(status().isOk())
                .andReturn();
        @SuppressWarnings("unchecked")
        List<StudentProfile> candidates =
                (List<StudentProfile>) result.getModelAndView().getModel().get("candidates");
        assertThat(candidates).hasSize(2);
        assertThat(result.getModelAndView().getModel().get("candidateQuery")).isEqualTo("");
    }
}
