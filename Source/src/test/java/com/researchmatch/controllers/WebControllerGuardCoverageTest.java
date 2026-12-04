package com.researchmatch.controllers;

import com.researchmatch.config.AccessDeniedException;
import com.researchmatch.config.InvalidRequestException;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.repository.ApplicationRepository;
import com.researchmatch.repository.StudentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.support.RedirectAttributesModelMap;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Last-mile coverage for defensive guards in {@link WebController} and
 * {@link ProfileValidation#isDuplicateEmailFailure(Throwable)}.
 *
 * <p>Each case is a branch that no happy-path or single-fault test reaches: a role that is not the student
 * view, a request that omits an optional profile field, an input that cannot produce a null window through
 * the HTTP layer, and a circular cause chain.
 */
class WebControllerGuardCoverageTest {

    private ResearchMatchFacade facade;
    private DemoRoleSession session;
    private WebController controller;

    @BeforeEach
    void setUp() {
        facade = mock(ResearchMatchFacade.class);
        session = mock(DemoRoleSession.class);
        controller = new WebController(facade, session, mock(ApplicationRepository.class),
                mock(StudentRepository.class));
    }

    private static StudentProfile storedStudent() {
        return new StudentProfile(7L, "Ada", "ada@example.com", "CS", 3, 12, "ada-dev");
    }

    /** A profile POST with every optional box absent (an older client or a direct call). */
    private String postProfileWithoutOptionalFields(RedirectAttributesModelMap redirect) {
        return controller.saveProfile(null, null, null, null, null, null, null, null, null,
                Map.of(), redirect);
    }

    // ------------------------------------------------------------------ apply: professor view

    @Test
    void applyFromTheProfessorViewIsRefusedAndRedirectsToTheBoard() {
        when(session.isStudentView()).thenReturn(false);
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();

        String view = controller.apply(5L, "I would like to join", redirect);

        assertThat(view).isEqualTo("redirect:/professor");
        assertThat(redirect.getFlashAttributes())
                .extractingByKey("errorMessage")
                .isEqualTo("Switch to the student view to apply to an opportunity.");
        // A refused action must not read or write the student or the facade.
        verify(session, never()).currentStudent();
        verifyNoInteractions(facade);
    }

    // ------------------------------------------------------------------ saveProfile: omitted optional fields

    @Test
    void omittingHoursAndGitHubKeepsTheStoredValues() {
        when(session.isStudentView()).thenReturn(true);
        StudentProfile stored = storedStudent();
        when(session.currentStudent()).thenReturn(stored);
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();

        String view = postProfileWithoutOptionalFields(redirect);

        assertThat(view).isEqualTo("redirect:/profile");
        assertThat(redirect.getFlashAttributes()).extractingByKey("successMessage").isEqualTo("Profile saved.");
        verify(facade).updateStudentProfile(eq(7L), any());
        assertThat(stored.getHoursPerWeek()).isEqualTo(12);
        assertThat(stored.getGithubUsername()).isEqualTo("ada-dev");
    }

    // ------------------------------------------------------------------ saveProfile: other expected failures

    @Test
    void anExpectedDomainFailureIsSurfacedWithItsOwnMessage() {
        when(session.isStudentView()).thenReturn(true);
        when(session.currentStudent()).thenReturn(storedStudent());
        doThrow(new InvalidRequestException("Profile could not be saved: nope"))
                .when(facade).updateStudentProfile(eq(7L), any());
        RedirectAttributesModelMap redirect = new RedirectAttributesModelMap();

        String view = postProfileWithoutOptionalFields(redirect);

        assertThat(view).isEqualTo("redirect:/profile");
        assertThat(redirect.getFlashAttributes())
                .extractingByKey("errorMessage").isEqualTo("Profile could not be saved: nope");
    }

    // ------------------------------------------------------------------ private helpers (defensive null guards)

    @Test
    void candidateSkillMapToleratesANullCandidateList() throws Exception {
        // The HTTP layer always passes a non-null list, so only a direct call reaches this guard.
        assertThat(invokeCandidateSkillMap(null)).isEmpty();

        StudentProfile candidate = new StudentProfile(7L, "Ada", "ada@example.com", "CS", 3, 10, null);
        assertThat(invokeCandidateSkillMap(List.of(candidate))).containsOnlyKeys(7L);
    }

    @Test
    void filterCandidatesReturnsAnEmptyListRatherThanNull() throws Exception {
        // A null candidate list with a search term could otherwise escape as null; the guard normalises it.
        assertThat(invokeFilterCandidates(null, "ada")).isEmpty();
        assertThat(invokeFilterCandidates(null, null)).isEmpty();
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, List<String>> invokeCandidateSkillMap(List<StudentProfile> candidates)
            throws Exception {
        var method = WebController.class.getDeclaredMethod("candidateSkillMap", List.class);
        method.setAccessible(true);
        return (Map<Long, List<String>>) method.invoke(null, candidates);
    }

    @SuppressWarnings("unchecked")
    private static List<StudentProfile> invokeFilterCandidates(List<StudentProfile> candidates, String q)
            throws Exception {
        var method = WebController.class.getDeclaredMethod("filterCandidates", List.class, String.class);
        method.setAccessible(true);
        return (List<StudentProfile>) method.invoke(null, candidates, q);
    }

    // ------------------------------------------------------------------ ProfileValidation

    @Test
    void aCircularCauseChainTerminatesInsteadOfLoopingForever() {
        // A cause that points at itself must not spin: the walk stops when cause == cause.getCause().
        Throwable selfReferencing = new IllegalStateException("self") {
            @Override
            public synchronized Throwable getCause() {
                return this;
            }
        };

        assertThat(ProfileValidation.isDuplicateEmailFailure(selfReferencing)).isFalse();
    }

    @Test
    void aDuplicateEmailDeepInTheCauseChainIsRecognised() {
        Throwable constraint = new RuntimeException(
                "Unique index or primary key violation: student_profiles(EMAIL)");
        Throwable wrapper = new RuntimeException("DataIntegrityViolationException", constraint);

        assertThat(ProfileValidation.isDuplicateEmailFailure(wrapper)).isTrue();
        assertThat(ProfileValidation.isDuplicateEmailFailure(
                new RuntimeException("something else entirely"))).isFalse();
    }

    @Test
    void anAccessDeniedIsNotMistakenForADuplicateEmail() {
        assertThat(ProfileValidation.isDuplicateEmailFailure(
                new AccessDeniedException("not your application"))).isFalse();
    }
}
