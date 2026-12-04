package com.researchmatch.integration;

import com.researchmatch.adapters.GitHubSkillAdapter;
import com.researchmatch.config.AdapterRegistry;
import com.researchmatch.config.IllegalStateTransitionException;
import com.researchmatch.controllers.ResearchMatchFacade;
import com.researchmatch.matching.MatchingEngine;
import com.researchmatch.models.Application;
import com.researchmatch.models.AuditEvent;
import com.researchmatch.models.FacultyProfile;
import com.researchmatch.models.MatchResult;
import com.researchmatch.models.Opportunity;
import com.researchmatch.models.SkillEvidence;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.pipeline.RecruitmentPipeline;
import com.researchmatch.repository.ApplicationRepository;
import com.researchmatch.repository.AuditEventRepository;
import com.researchmatch.repository.FacultyRepository;
import com.researchmatch.repository.OpportunityRepository;
import com.researchmatch.repository.SkillEvidenceRepository;
import com.researchmatch.repository.StudentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.web.client.RestClient;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end and boundary-value tests (Member 5) that drive the whole system through the public
 * {@link ResearchMatchFacade} against the real Spring context and H2 database.
 *
 * <p>Each test creates its own uniquely-identified student/faculty/opportunity so independent tests never
 * collide. The test database is seeded by {@code DataSeeder}, so it is never assumed empty.
 */
@SpringBootTest
@AutoConfigureMockMvc
class EndToEndWorkflowTest {

    @Autowired
    private ResearchMatchFacade facade;

    @Autowired
    private AuditEventRepository auditEventRepository;

    // Collaborators needed to build a facade around a live (mocked-transport) adapter.
    @Autowired
    private StudentRepository studentRepository;
    @Autowired
    private FacultyRepository facultyRepository;
    @Autowired
    private OpportunityRepository opportunityRepository;
    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private MockMvc mvc;
    @Autowired
    private SkillEvidenceRepository skillEvidenceRepository;    @Autowired
    private MatchingEngine matchingEngine;
    @Autowired
    private RecruitmentPipeline recruitmentPipeline;

    /**
     * A facade whose GitHub adapter does a real (mocked-transport) lookup, so imported evidence is genuine
     * and therefore promoted to verified skills. The autowired {@code facade} runs the adapters in offline
     * mode, whose results are sample data and deliberately never promoted.
     */
    private ResearchMatchFacade liveFacade(String username, String reposJson) {
        RestClient.Builder builder = RestClient.builder().baseUrl("https://api.github.com");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        server.expect(requestTo("https://api.github.com/users/" + username + "/repos?per_page=100"))
                .andRespond(withSuccess(reposJson, MediaType.APPLICATION_JSON));
        GitHubSkillAdapter adapter = new GitHubSkillAdapter("ghp_test_token", builder.build());
        return new ResearchMatchFacade(studentRepository, facultyRepository, opportunityRepository,
                applicationRepository, skillEvidenceRepository, matchingEngine, recruitmentPipeline,
                new AdapterRegistry(List.of(adapter)));
    }

    private static String uniqueEmail(String prefix) {
        return prefix + "+" + UUID.randomUUID() + "@my.cityu.edu.hk";
    }

    private StudentProfile newStudent(int academicYear, int hoursPerWeek) {
        StudentProfile student = new StudentProfile();
        student.setName("Test Student " + UUID.randomUUID());
        student.setEmail(uniqueEmail("student"));
        student.setMajor("Computer Science");
        student.setAcademicYear(academicYear);
        student.setHoursPerWeek(hoursPerWeek);
        student.setGithubUsername("java-wizard");
        return facade.saveStudent(student);
    }

    private FacultyProfile newFaculty() {
        FacultyProfile faculty = new FacultyProfile();
        faculty.setName("Prof. Test " + UUID.randomUUID());
        faculty.setDepartment("Computer Science");
        faculty.setResearchAreas(new LinkedHashSet<>(Set.of("Natural Language Processing")));
        return facade.getFacultyRepository().save(faculty);
    }

    private Opportunity newOpportunity(Long facultyId, int hoursPerWeek, int minAcademicYear,
                                       boolean beginnerFriendly, Set<String> requiredSkills) {
        Opportunity opportunity = new Opportunity();
        opportunity.setFacultyId(facultyId);
        opportunity.setTitle("Opportunity " + UUID.randomUUID());
        opportunity.setDescription("A research opportunity for end-to-end testing.");
        opportunity.setRequiredSkills(new LinkedHashSet<>(requiredSkills));
        opportunity.setHoursPerWeek(hoursPerWeek);
        opportunity.setCompensationType("CREDIT");
        opportunity.setBeginnerFriendly(beginnerFriendly);
        opportunity.setMaxApplicants(3);
        opportunity.setMinAcademicYear(minAcademicYear);
        return facade.saveOpportunity(opportunity);
    }

    // ---------------------------------------------------------------- full happy path

    @Test
    void fullFlow_importSkills_rank_match_apply_and_lifecycle_withAudit() {
        StudentProfile student = newStudent(3, 12);
        FacultyProfile faculty = newFaculty();
        Opportunity opportunity = newOpportunity(faculty.getId(), 8, 1, true, Set.of("Python"));

        // 1. Import GitHub skills through a live lookup: 2 of 4 repositories are Java, so confidence 0.50.
        ResearchMatchFacade live = liveFacade("live-java-dev", """
                [{"name":"svc-a","language":"Java","topics":["spring"]},
                 {"name":"svc-b","language":"Java","topics":[]},
                 {"name":"web","language":"JavaScript","topics":[]},
                 {"name":"notes","language":"Python","topics":[]}]
                """);
        List<SkillEvidence> imported = live.importSkills(student.getId(), "github", "live-java-dev");
        assertThat(imported).isNotEmpty();
        assertThat(imported).allSatisfy(row -> {
            assertThat(row.getStudentId()).isEqualTo(student.getId());
            // Real evidence, not sample data: verified and eligible for promotion.
            assertThat(row.isVerifiedByStudent()).isTrue();
        });
        List<String> skillNames = imported.stream().map(SkillEvidence::getSkillName).toList();
        assertThat(skillNames).contains("Java");

        // Imported skills are promoted to verified skills on the profile, visible to matching.
        StudentProfile reloaded = facade.getStudent(student.getId());
        assertThat(reloaded.getVerifiedSkills()).contains("Java");

        // 2. Run the matching engine -> ranked opportunities with explanations.
        List<MatchResult> ranked = facade.recommend(student.getId(), "balanced");
        assertThat(ranked).isNotEmpty();
        assertThat(ranked).allSatisfy(result -> {
            assertThat(result.getStudentId()).isEqualTo(student.getId());
            assertThat(result.isEligible()).isTrue();
            assertThat(result.getExplanationSummary()).isNotBlank();
        });
        // The freshly-created opportunity must be part of the eligible ranking.
        assertThat(ranked).extracting(MatchResult::getOpportunityId).contains(opportunity.getId());

        // Single-pair evaluation carries the same explanation contract.
        MatchResult single = facade.match(student.getId(), opportunity.getId());
        assertThat(single.isEligible()).isTrue();
        assertThat(single.getExplanationSummary()).isNotBlank();

        // 3. Submit an application, then shortlist -> interview -> accept.
        Application application = facade.submitApplication(student.getId(), opportunity.getId(),
                "I would love to contribute to this project.");
        assertThat(application.getId()).isNotNull();
        assertThat(application.getStatus()).isEqualTo(Application.Status.NEW);

        Application shortlisted = facade.shortlist(application.getId(), faculty.getId());
        assertThat(shortlisted.getStatus()).isEqualTo(Application.Status.SHORTLISTED);

        Application interview = facade.scheduleInterview(application.getId(), faculty.getId());
        assertThat(interview.getStatus()).isEqualTo(Application.Status.INTERVIEW);

        Application accepted = facade.accept(application.getId(), faculty.getId());
        assertThat(accepted.getStatus()).isEqualTo(Application.Status.ACCEPTED);

        // 4. The audit trail records every transition (submit + shortlist + interview + accept).
        List<AuditEvent> events =
                auditEventRepository.findByEntityIdOrderByTimestampDesc(application.getId());
        assertThat(events).hasSize(4);
        assertThat(events).allSatisfy(event -> {
            assertThat(event.getAction()).isEqualTo("APPLICATION_STATUS_CHANGED");
            assertThat(event.getEntityId()).isEqualTo(application.getId());
        });
        String allDetails = events.stream().map(AuditEvent::getDetails).reduce("", (a, b) -> a + " | " + b);
        assertThat(allDetails)
                .contains("NEW to NEW")                    // submit
                .contains("NEW to SHORTLISTED")            // shortlist
                .contains("SHORTLISTED to INTERVIEW")      // interview
                .contains("INTERVIEW to ACCEPTED");        // accept
    }

    // ---------------------------------------------------------------- privacy enforcement

    @Test
    void discoverCandidates_neverReturnsStudentsNotSearchableByFaculty() {
        FacultyProfile faculty = newFaculty();
        Opportunity opportunity = newOpportunity(faculty.getId(), 6, 1, true, Set.of("Python"));

        StudentProfile hidden = newStudent(2, 10);
        // Default privacy: must be non-searchable (never opt in implicitly).
        assertThat(hidden.isSearchableByFaculty()).isFalse();

        StudentProfile visible = newStudent(2, 10);
        visible.setSearchableByFaculty(true);
        visible = facade.saveStudent(visible);

        // Both apply; the filter must ignore privacy-insensitive application activity.
        Application hiddenApp = facade.submitApplication(hidden.getId(), opportunity.getId(), "statement");
        facade.submitApplication(visible.getId(), opportunity.getId(), "statement");
        assertThat(hiddenApp.getStatus()).isEqualTo(Application.Status.NEW);

        List<StudentProfile> candidates = facade.discoverCandidates(faculty.getId());

        assertThat(candidates).extracting(StudentProfile::getId)
                .contains(visible.getId())
                .doesNotContain(hidden.getId());
        assertThat(candidates).allSatisfy(candidate -> assertThat(candidate.isSearchableByFaculty()).isTrue());
    }

    // ---------------------------------------------------------------- equivalence partitioning + BVA
    // Hours: below / at / above the opportunity's required weekly hours.

    @Test
    void hoursEquivalencePartitions_andBoundaries() {
        FacultyProfile faculty = newFaculty();
        int required = 10;
        Opportunity opportunity = newOpportunity(faculty.getId(), required, 1, true, Set.of("Python"));

        // below the boundary (required - 1) -> ineligible
        StudentProfile below = newStudent(2, required - 1);
        assertThat(facade.match(below.getId(), opportunity.getId()).isEligible()).isFalse();

        // exactly at the boundary -> eligible
        StudentProfile at = newStudent(2, required);
        assertThat(facade.match(at.getId(), opportunity.getId()).isEligible()).isTrue();

        // above the boundary (required + 1) -> eligible
        StudentProfile above = newStudent(2, required + 1);
        assertThat(facade.match(above.getId(), opportunity.getId()).isEligible()).isTrue();
    }

    // Academic year: minAcademicYear partitions with boundary values.

    @Test
    void academicYearEquivalencePartitions_andBoundaries() {
        FacultyProfile faculty = newFaculty();
        int minYear = 3;
        Opportunity opportunity = newOpportunity(faculty.getId(), 5, minYear, true, Set.of("Python"));

        // below minimum (minYear - 1) -> ineligible
        StudentProfile lower = newStudent(minYear - 1, 10);
        assertThat(facade.match(lower.getId(), opportunity.getId()).isEligible()).isFalse();

        // exactly the minimum -> eligible
        StudentProfile exact = newStudent(minYear, 10);
        assertThat(facade.match(exact.getId(), opportunity.getId()).isEligible()).isTrue();

        // above the minimum (minYear + 1) -> eligible
        StudentProfile higher = newStudent(minYear + 1, 10);
        assertThat(facade.match(higher.getId(), opportunity.getId()).isEligible()).isTrue();

        // unspecified academic year (null) -> ineligible when a minimum is required
        StudentProfile unknownYear = newStudent(1, 10);
        unknownYear.setAcademicYear(null);
        unknownYear = facade.saveStudent(unknownYear);
        assertThat(facade.match(unknownYear.getId(), opportunity.getId()).isEligible()).isFalse();
    }

    // ---------------------------------------------------------------- invalid pipeline transitions

    @Test
    void invalidTransitions_throwAndDoNotChangeStateOrAudit() {
        StudentProfile student = newStudent(3, 10);
        FacultyProfile faculty = newFaculty();
        Opportunity opportunity = newOpportunity(faculty.getId(), 5, 1, true, Set.of("Python"));

        Application application = facade.submitApplication(student.getId(), opportunity.getId(), "statement");
        Long appId = application.getId();
        int auditAfterSubmit = auditEventRepository.findByEntityIdOrderByTimestampDesc(appId).size();
        assertThat(auditAfterSubmit).isEqualTo(1);

        // Interview before shortlist is disallowed (NEW -> INTERVIEW).
        assertThatThrownBy(() -> facade.scheduleInterview(appId, faculty.getId()))
                .isInstanceOf(IllegalStateTransitionException.class);
        // Accept straight from NEW is disallowed.
        assertThatThrownBy(() -> facade.accept(appId, faculty.getId()))
                .isInstanceOf(IllegalStateTransitionException.class);

        // State unchanged and no audit events written by rejected attempts.
        assertThat(facade.getApplicationRepository().findById(appId).orElseThrow().getStatus())
                .isEqualTo(Application.Status.NEW);
        assertThat(auditEventRepository.findByEntityIdOrderByTimestampDesc(appId)).hasSize(1);

        // Move legally to ACCEPTED.
        facade.shortlist(appId, faculty.getId());
        facade.scheduleInterview(appId, faculty.getId());
        facade.accept(appId, faculty.getId());

        int auditAtAccepted = auditEventRepository.findByEntityIdOrderByTimestampDesc(appId).size();
        assertThat(auditAtAccepted).isEqualTo(4);

        // ACCEPTED is terminal: further transitions are rejected without side effects.
        assertThatThrownBy(() -> facade.shortlist(appId, faculty.getId()))
                .isInstanceOf(IllegalStateTransitionException.class);
        assertThatThrownBy(() -> facade.reject(appId, faculty.getId()))
                .isInstanceOf(IllegalStateTransitionException.class);

        assertThat(facade.getApplicationRepository().findById(appId).orElseThrow().getStatus())
                .isEqualTo(Application.Status.ACCEPTED);
        assertThat(auditEventRepository.findByEntityIdOrderByTimestampDesc(appId)).hasSize(4);
    }

    // ---------------------------------------------------------------- ranking strategy coverage

    @Test
    void recommend_supportsEveryStrategy_andRejectsUnknown() {
        StudentProfile student = newStudent(3, 12);
        newFaculty();

        for (String strategy : Arrays.asList("balanced", "beginner-friendly", "skill-strict", null, "  ")) {
            List<MatchResult> ranked = facade.recommend(student.getId(), strategy);
            assertThat(ranked).isNotNull();
            assertThat(ranked).allSatisfy(result -> assertThat(result.getStudentId()).isEqualTo(student.getId()));
        }

        assertThatThrownBy(() -> facade.recommend(student.getId(), "does-not-exist"))
                .isInstanceOf(com.researchmatch.config.InvalidRequestException.class);
    }

    /**
     * Issue #45: the demo could only ever reach the lowest-id professor, so every seeded professor except the
     * first was unreachable in the UI and cross-faculty behaviour could not be hand-tested.
     */
    @Test
    void switchingProfessorChangesWhoseBoardIsShown() throws Exception {
        List<FacultyProfile> faculties = facultyRepository.findAll();
        assertThat(faculties).hasSizeGreaterThanOrEqualTo(2);
        FacultyProfile first = faculties.get(0);
        FacultyProfile second = faculties.get(1);
        MockHttpSession httpSession = new MockHttpSession();

        // Professor view starts on the default (lowest-id) faculty.
        mvc.perform(post("/switch-role").session(httpSession).param("role", "PROFESSOR"))
                .andExpect(redirectedUrl("/professor"));
        mvc.perform(get("/api/session").session(httpSession))
                .andExpect(jsonPath("$.facultyId").value(first.getId()));

        // Switching shows the second professor, and switching back shows the first.
        mvc.perform(post("/switch-faculty").session(httpSession).param("facultyId", second.getId().toString()))
                .andExpect(redirectedUrl("/professor"));
        mvc.perform(get("/api/session").session(httpSession))
                .andExpect(jsonPath("$.facultyId").value(second.getId()))
                .andExpect(jsonPath("$.facultyName").value(second.getName()))
                .andExpect(jsonPath("$.role").value("PROFESSOR"));

        // The board really is that professor's: their own opportunities, not the other professor's.
        MvcResult page = mvc.perform(get("/professor").session(httpSession)).andExpect(status().isOk()).andReturn();
        String html = page.getResponse().getContentAsString();
        for (Opportunity opportunity : facade.opportunitiesForFaculty(second.getId())) {
            assertThat(html).contains(opportunity.getTitle());
        }
        for (Opportunity opportunity : facade.opportunitiesForFaculty(first.getId())) {
            assertThat(html).doesNotContain(opportunity.getTitle());
        }

        mvc.perform(post("/switch-faculty").session(httpSession).param("facultyId", first.getId().toString()));
        mvc.perform(get("/api/session").session(httpSession))
                .andExpect(jsonPath("$.facultyId").value(first.getId()));
    }
}
