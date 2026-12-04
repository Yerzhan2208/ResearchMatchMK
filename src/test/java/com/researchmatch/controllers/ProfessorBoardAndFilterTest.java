package com.researchmatch.controllers;

import com.researchmatch.models.Application;
import com.researchmatch.config.ResourceNotFoundException;
import com.researchmatch.models.FacultyProfile;
import com.researchmatch.models.Opportunity;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.repository.ApplicationRepository;
import com.researchmatch.repository.StudentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regression tests for issues #44 (board shows names/titles/statements instead of ids) and #49 (candidate filter
 * searches claimed skills too, and the card shows those same skills).
 */
class ProfessorBoardAndFilterTest {

    private ResearchMatchFacade facade;
    private DemoRoleSession session;
    private ApplicationRepository applicationRepository;
    private StudentRepository studentRepository;
    private WebController controller;

    @BeforeEach
    void setUp() {
        facade = mock(ResearchMatchFacade.class);
        session = mock(DemoRoleSession.class);
        applicationRepository = mock(ApplicationRepository.class);
        studentRepository = mock(StudentRepository.class);
        controller = new WebController(facade, session, applicationRepository, studentRepository);
    }

    private FacultyProfile faculty() {
        FacultyProfile f = new FacultyProfile();
        f.setId(3L);
        f.setName("Dr. Lee");
        return f;
    }

    private StudentProfile student(Long id, String name) {
        StudentProfile s = new StudentProfile();
        s.setId(id);
        s.setName(name);
        s.setEmail(name.toLowerCase() + "@example.com");
        return s;
    }

    private Application application(Long id, Long studentId, Long opportunityId, Application.Status status) {
        Application app = new Application(id, studentId, opportunityId);
        app.setStatus(status);
        return app;
    }

    // ---------------------------------------------------------------- #44: board cards

    @Test
    @SuppressWarnings("unchecked")
    void boardCardsCarryStudentNameAndOpportunityTitle() {
        Opportunity nlp = new Opportunity(10L, 3L, "NLP for Feedback", "d");
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(nlp));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        Application app = application(1L, 7L, 10L, Application.Status.NEW);
        app.setStatement("I build parsers");
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(List.of(app));
        when(facade.findStudent(7L)).thenReturn(Optional.of(student(7L, "Ada")));

        ExtendedModelMap model = new ExtendedModelMap();
        controller.professor(null, model);

        Map<String, List<BoardCardView>> board = (Map<String, List<BoardCardView>>) model.get("board");
        List<BoardCardView> newColumn = board.get("NEW");
        assertThat(newColumn).hasSize(1);
        BoardCardView card = newColumn.get(0);
        assertThat(card.application()).isSameAs(app);
        assertThat(card.studentName()).isEqualTo("Ada");
        assertThat(card.opportunityTitle()).isEqualTo("NLP for Feedback");
        assertThat(card.application().getStatement()).isEqualTo("I build parsers");
        // The title comes from the list already loaded for the page, not a second lookup.
        verify(facade, never()).getOpportunity(10L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void boardLooksUpEachStudentNameOnlyOnce() {
        Opportunity nlp = new Opportunity(10L, 3L, "NLP", "d");
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(nlp));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        Application first = application(1L, 7L, 10L, Application.Status.NEW);
        Application second = application(2L, 7L, 10L, Application.Status.SHORTLISTED);
        when(applicationRepository.findByOpportunityId(10L)).thenReturn(Arrays.asList(first, second));
        when(facade.findStudent(7L)).thenReturn(Optional.of(student(7L, "Ada")));

        ExtendedModelMap model = new ExtendedModelMap();
        controller.professor(null, model);

        verify(facade, times(1)).findStudent(7L);
        Map<String, List<BoardCardView>> board = (Map<String, List<BoardCardView>>) model.get("board");
        assertThat(board.get("NEW")).extracting(BoardCardView::studentName).containsExactly("Ada");
        assertThat(board.get("SHORTLISTED")).extracting(BoardCardView::studentName).containsExactly("Ada");
    }

    @Test
    @SuppressWarnings("unchecked")
    void boardFallsBackWhenApplicantIsMissingBlankOrFails() {
        Opportunity opp = new Opportunity(10L, 3L, "  ", "d");
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of(opp));
        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        Application unknown = application(1L, 7L, 10L, Application.Status.NEW);
        Application blank = application(2L, 8L, 10L, Application.Status.NEW);
        Application failing = application(3L, 9L, 10L, Application.Status.NEW);
        Application noStudent = application(4L, null, 10L, Application.Status.NEW);
        when(applicationRepository.findByOpportunityId(10L))
                .thenReturn(Arrays.asList(unknown, blank, failing, noStudent));
        when(facade.findStudent(7L)).thenReturn(Optional.empty());
        when(facade.findStudent(8L)).thenReturn(Optional.of(student(8L, "  ")));
        when(facade.findStudent(9L)).thenThrow(new ResourceNotFoundException("Student 9 not found"));

        ExtendedModelMap model = new ExtendedModelMap();
        controller.professor(null, model);

        List<BoardCardView> cards = (List<BoardCardView>) ((Map<?, ?>) model.get("board")).get("NEW");
        assertThat(cards).hasSize(4);
        // A blank title and a missing/blank/unresolvable applicant all fall back to the template's id rendering.
        assertThat(cards).allSatisfy(card -> {
            assertThat(card.studentName()).isNull();
            assertThat(card.opportunityTitle()).isNull();
        });
        verify(facade, never()).findStudent(null);
    }

    // ---------------------------------------------------------------- #49: candidate filter

    @Test
    @SuppressWarnings("unchecked")
    void filterMatchesAClaimedOnlySkill() {
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        StudentProfile python = student(7L, "Ada");
        python.setClaimedSkills(new LinkedHashSet<>(List.of("Python", "SQL")));
        python.setVerifiedSkills(new LinkedHashSet<>());
        when(facade.discoverCandidates(3L)).thenReturn(List.of(python));

        ExtendedModelMap model = new ExtendedModelMap();
        controller.professor("python", model);

        List<StudentProfile> filtered = (List<StudentProfile>) model.get("candidates");
        assertThat(filtered).extracting(StudentProfile::getName).containsExactly("Ada");
    }

    @Test
    @SuppressWarnings("unchecked")
    void filterStillMatchesAVerifiedOnlySkill() {
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        StudentProfile verified = student(7L, "Ada");
        verified.setClaimedSkills(new LinkedHashSet<>());
        verified.setVerifiedSkills(new LinkedHashSet<>(List.of("Rust")));
        when(facade.discoverCandidates(3L)).thenReturn(List.of(verified));

        ExtendedModelMap model = new ExtendedModelMap();
        controller.professor("rust", model);

        assertThat((List<StudentProfile>) model.get("candidates")).hasSize(1);
    }

    @Test
    @SuppressWarnings("unchecked")
    void filterStillMatchesNamesAndRejectsNonMatches() {
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        StudentProfile ada = student(7L, "Ada");
        ada.setClaimedSkills(new LinkedHashSet<>(List.of("Python")));
        when(facade.discoverCandidates(3L)).thenReturn(List.of(ada));

        ExtendedModelMap byName = new ExtendedModelMap();
        controller.professor("ada", byName);
        assertThat((List<StudentProfile>) byName.get("candidates")).hasSize(1);

        ExtendedModelMap noMatch = new ExtendedModelMap();
        controller.professor("cobol", noMatch);
        assertThat((List<StudentProfile>) noMatch.get("candidates")).isEmpty();
    }

    @Test
    @SuppressWarnings("unchecked")
    void candidateSkillsSnapshotShowsClaimedThenVerifiedWithoutDuplicates() {
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        StudentProfile candidate = student(7L, "Ada");
        LinkedHashSet<String> claimed = new LinkedHashSet<>();
        claimed.add("Python");
        claimed.add(null);
        claimed.add("  ");
        candidate.setClaimedSkills(claimed);
        candidate.setVerifiedSkills(new LinkedHashSet<>(List.of("Python", "Rust")));
        when(facade.discoverCandidates(3L)).thenReturn(List.of(candidate));

        ExtendedModelMap model = new ExtendedModelMap();
        controller.professor(null, model);

        Map<Long, List<String>> skills = (Map<Long, List<String>>) model.get("candidateSkills");
        assertThat(skills).containsOnlyKeys(7L);
        assertThat(skills.get(7L)).containsExactly("Python", "Rust");
    }

    @Test
    @SuppressWarnings("unchecked")
    void candidateSkillsMapSkipsNullCandidatesAndToleratesNoCandidates() {
        when(session.currentFaculty()).thenReturn(faculty());
        when(facade.opportunitiesForFaculty(3L)).thenReturn(List.of());
        StudentProfile noId = new StudentProfile();
        noId.setName("Nobody");
        when(facade.discoverCandidates(3L)).thenReturn(Arrays.asList(null, noId, student(7L, "Ada")));

        ExtendedModelMap model = new ExtendedModelMap();
        controller.professor(null, model);

        Map<Long, List<String>> skills = (Map<Long, List<String>>) model.get("candidateSkills");
        assertThat(skills).containsOnlyKeys(7L);

        when(facade.discoverCandidates(3L)).thenReturn(List.of());
        ExtendedModelMap none = new ExtendedModelMap();
        controller.professor(null, none);
        assertThat((Map<?, ?>) none.get("candidateSkills")).isEmpty();
    }

    // ---------------------------------------------------------------- helpers of the helper

    @Test
    void displaySkillsIsNullSafe() {
        assertThat(CandidateSkillSearch.displaySkills(null)).isEmpty();
        StudentProfile bare = new StudentProfile();
        bare.setClaimedSkills(null);
        bare.setVerifiedSkills(null);
        assertThat(CandidateSkillSearch.displaySkills(bare)).isEmpty();
        assertThat(CandidateSkillSearch.matchesSkill(bare, "python")).isFalse();
        assertThat(CandidateSkillSearch.matchesSkill(null, "python")).isFalse();
        assertThat(CandidateSkillSearch.matchesSkill(student(1L, "Ada"), null)).isFalse();
    }
}
