package com.researchmatch.controllers;

import com.researchmatch.config.ResearchMatchException;
import com.researchmatch.factory.OpportunityBuilder;
import com.researchmatch.models.Application;
import com.researchmatch.models.FacultyProfile;
import com.researchmatch.models.MatchResult;
import com.researchmatch.models.Opportunity;
import com.researchmatch.models.SkillEvidence;
import com.researchmatch.models.StudentProfile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Member 4 JSON API: a thin REST surface over the same {@link ResearchMatchFacade} the web UI uses.
 *
 * <p>Every endpoint delegates to the facade; failures are translated to problem-style JSON with an
 * appropriate status. Business rules never live here.
 */
@RestController
@RequestMapping("/api")
public class ApiController {

    private final ResearchMatchFacade facade;
    private final DemoRoleSession session;

    public ApiController(ResearchMatchFacade facade, DemoRoleSession session) {
        this.facade = facade;
        this.session = session;
    }

    // ---------------------------------------------------------------- demo role

    /**
     * The student this session acts as, or a 404 when the demo has none.
     *
     * <p>Used by the {@code /students/{id}/...} endpoints, which must never trust the id in the path (issue #39).
     */
    private StudentProfile currentStudentOrNull() {
        StudentProfile student = session.currentStudent();
        if (student == null) {
            throw new com.researchmatch.config.ResourceNotFoundException("No demo student available");
        }
        return student;
    }

    /**
     * 403 unless the session is in the student's view (issue #58).
     *
     * <p>{@code currentStudent()} resolves for any role, so every student-side <em>write</em> must check the
     * role itself: the professor view is for hiring, not for acting as the student.
     */
    private void requireStudentView() {
        if (!session.isStudentView()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Switch to the student view to change a student profile or apply.");
        }
    }

    /** 403 for a path student id that is not the session's own; the caller may only read their own rows. */
    private static ResponseStatusException forbiddenStudent(Long requestedId) {
        return new ResponseStatusException(HttpStatus.FORBIDDEN,
                "Students may only read their own data (requested student " + requestedId + ").");
    }

    @GetMapping("/session")
    public Map<String, Object> session() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("role", session.getRole().name());
        StudentProfile student = session.currentStudent();
        body.put("studentId", student == null ? null : student.getId());
        FacultyProfile faculty = session.currentFaculty();
        body.put("facultyId", faculty == null ? null : faculty.getId());
        body.put("facultyName", faculty == null ? null : faculty.getName());
        return body;
    }

    @PostMapping("/session/role")
    public Map<String, Object> switchRole(@RequestParam("role") String role) {
        DemoRoleSession.Role target = DemoRoleSession.Role.valueOf(role.trim().toUpperCase(Locale.ROOT));
        session.setRole(target);
        return Map.of("role", target.name());
    }

    // ---------------------------------------------------------------- discovery + matching

    @GetMapping("/discover")
    public Map<String, Object> discover(@RequestParam(value = "strategy", required = false) String strategy) {
        StudentProfile student = session.currentStudent();
        if (student == null) {
            throw new com.researchmatch.config.ResourceNotFoundException("No demo student available");
        }
        List<MatchResult> ranked = facade.recommend(student.getId(), strategy);
        List<Map<String, Object>> items = new ArrayList<>();
        for (MatchResult match : ranked) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("opportunityId", match.getOpportunityId());
            item.put("totalScore", match.getTotalScore());
            item.put("eligible", match.isEligible());
            item.put("matchedSkills", match.getMatchedSkills());
            item.put("missingSkills", match.getMissingSkills());
            item.put("explanation", match.getExplanationSummary());
            item.put("recommendedPrep", match.getRecommendedPrep());
            items.add(item);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("strategy", strategy == null || strategy.isBlank() ? "balanced" : strategy);
        body.put("items", items);
        return body;
    }

    @GetMapping("/students/{id}/matches/{opportunityId}")
    public MatchResult match(@PathVariable("id") Long studentId,
                             @PathVariable("opportunityId") Long opportunityId) {
        StudentProfile viewer = currentStudentOrNull();
        if (studentId != null && !studentId.equals(viewer.getId())) {
            throw forbiddenStudent(studentId);
        }
        return facade.match(viewer.getId(), opportunityId);
    }

    // ---------------------------------------------------------------- applications

    @PostMapping("/applications")
    public ResponseEntity<Application> apply(@RequestBody ApplyRequest request) {
        // Issue #58: applying is a student action. The professor view used to be able to apply *as* the demo
        // student, because only the role check below the transition endpoint existed.
        requireStudentView();
        StudentProfile student = session.currentStudent();
        if (student == null) {
            throw new com.researchmatch.config.ResourceNotFoundException("No demo student available");
        }
        if (request == null || request.opportunityId() == null) {
            throw new com.researchmatch.config.InvalidRequestException("opportunityId is required");
        }
        Application application = facade.submitApplication(student.getId(), request.opportunityId(), request.statement());
        return ResponseEntity.status(HttpStatus.CREATED).body(application);
    }

    @GetMapping("/students/{id}/applications")
    public List<Application> applications(@PathVariable("id") Long studentId) {
        StudentProfile viewer = currentStudentOrNull();
        if (studentId != null && !studentId.equals(viewer.getId())) {
            throw forbiddenStudent(studentId);
        }
        return facade.applicationsForStudent(viewer.getId());
    }

    @PostMapping("/applications/{id}/transition")
    public Application transition(@PathVariable("id") Long applicationId,
                                  @RequestParam("action") String action) {
        // Hiring moves are a professor action: a STUDENT session has no faculty id and is refused (issue #38).
        FacultyProfile actingFaculty = session.isStudentView() ? null : session.currentFaculty();
        Long actingFacultyId = actingFaculty == null ? null : actingFaculty.getId();
        return switch (action == null ? "" : action.trim().toLowerCase()) {
            case "shortlist" -> facade.shortlist(applicationId, actingFacultyId);
            case "interview" -> facade.scheduleInterview(applicationId, actingFacultyId);
            case "accept" -> facade.accept(applicationId, actingFacultyId);
            case "reject" -> facade.reject(applicationId, actingFacultyId);
            default -> throw new com.researchmatch.config.InvalidRequestException("Unknown action: " + action);
        };
    }

    // ---------------------------------------------------------------- opportunities + faculty

    @PostMapping("/opportunities")
    public ResponseEntity<Opportunity> createOpportunity(@RequestBody OpportunityRequest request) {
        // Publishing is a professor action (issue #57): without this, a STUDENT session created the row and it
        // was attributed to whichever seeded professor currentFaculty() happened to resolve.
        if (session.getRole() != DemoRoleSession.Role.PROFESSOR) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Switch to the professor view to publish an opportunity.");
        }
        FacultyProfile faculty = session.currentFaculty();
        if (faculty == null) {
            throw new com.researchmatch.config.ResourceNotFoundException("No demo faculty available");
        }
        if (request == null) {
            throw new com.researchmatch.config.InvalidRequestException("Request body is required");
        }
        Opportunity opportunity = new OpportunityBuilder()
                .facultyId(faculty.getId())
                .title(request.title())
                .description(request.description())
                .requiredSkills(csv(request.requiredSkills()))
                .preferredSkills(csv(request.preferredSkills()))
                .hoursPerWeek(request.hoursPerWeek())
                .compensationType(request.compensationType())
                .beginnerFriendly(request.beginnerFriendly())
                .maxApplicants(request.maxApplicants())
                .build();
        Opportunity saved = facade.saveOpportunity(opportunity);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @GetMapping("/faculties/{id}/opportunities")
    public List<Opportunity> opportunities(@PathVariable("id") Long facultyId) {
        return facade.opportunitiesForFaculty(facultyId);
    }

    @GetMapping("/faculties/{id}/candidates")
    public List<StudentProfile> candidates(@PathVariable("id") Long facultyId) {
        if (session.getRole() != DemoRoleSession.Role.PROFESSOR) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Switch to the professor view to see candidates.");
        }
        FacultyProfile faculty = session.currentFaculty();
        if (faculty == null) {
            throw new com.researchmatch.config.ResourceNotFoundException("No demo faculty available");
        }
        if (!facultyId.equals(faculty.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Candidates are scoped to the current demo faculty.");
        }
        return facade.discoverCandidates(faculty.getId());
    }

    // ---------------------------------------------------------------- profile + import

    @GetMapping("/profile")
    public StudentProfile profile() {
        StudentProfile student = session.currentStudent();
        if (student == null) {
            throw new com.researchmatch.config.ResourceNotFoundException("No demo student available");
        }
        return student;
    }

    /**
     * Imports skills for the current demo student from the account saved on their own profile.
     *
     * <p>The handle is <strong>never</strong> taken from the request: a caller-supplied {@code handle} let a student
     * import someone else's GitHub/OpenAlex evidence (issue #40). It is resolved from the session student's profile,
     * exactly like {@link WebController#importSkills}. A {@code handle} parameter, if sent, must match the saved
     * one; anything else is rejected rather than silently ignored.
     *
     * @throws ResponseStatusException 403 when a handle is supplied that is not the student's own
     * @throws com.researchmatch.config.InvalidRequestException when no handle is saved on the profile
     */
    @PostMapping("/profile/import")
    public List<SkillEvidence> importSkills(@RequestParam(value = "source", required = false) String source,
                                            @RequestParam(value = "handle", required = false) String handle) {
        // Issue #58: only the student's own view may write to the student's profile.
        requireStudentView();
        StudentProfile student = session.currentStudent();
        if (student == null) {
            throw new com.researchmatch.config.ResourceNotFoundException("No demo student available");
        }
        String ownedHandle = student.getGithubUsername();
        if (handle != null && !handle.isBlank()
                && (ownedHandle == null || !ownedHandle.trim().equalsIgnoreCase(handle.trim()))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Skills can only be imported for the account saved on your own profile.");
        }
        if (ownedHandle == null || ownedHandle.isBlank()) {
            throw new com.researchmatch.config.InvalidRequestException(
                    "Save a GitHub username on your profile before importing skills.");
        }
        return facade.importSkills(student.getId(), source, ownedHandle.trim());
    }

    @GetMapping("/import-sources")
    public List<String> importSources() {
        return facade.importSources();
    }

    // ---------------------------------------------------------------- error handling

    @ExceptionHandler(com.researchmatch.config.ResourceNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(ResearchMatchException e) {
        return problem(HttpStatus.NOT_FOUND, e);
    }

    @ExceptionHandler(com.researchmatch.config.AccessDeniedException.class)
    public ResponseEntity<Map<String, Object>> handleForbidden(ResearchMatchException e) {
        return problem(HttpStatus.FORBIDDEN, e);
    }

    @ExceptionHandler({com.researchmatch.config.InvalidRequestException.class,
            com.researchmatch.config.IllegalStateTransitionException.class,
            com.researchmatch.config.DuplicateEntityException.class})
    public ResponseEntity<Map<String, Object>> handleBadRequest(ResearchMatchException e) {
        return problem(HttpStatus.BAD_REQUEST, e);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, e);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class,
            MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String, Object>> handleBadInput(Exception e) {
        return problem(HttpStatus.BAD_REQUEST, e);
    }

    private static ResponseEntity<Map<String, Object>> problem(HttpStatus status, Exception e) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status.value());
        body.put("error", status.getReasonPhrase());
        body.put("message", e.getMessage());
        return ResponseEntity.status(status).body(body);
    }

    private static List<String> csv(List<String> values) {
        return values == null ? List.of() : values;
    }

    /** Request body for creating an application. */
    public record ApplyRequest(Long opportunityId, String statement) {
    }

    /** Request body for publishing an opportunity. */
    public record OpportunityRequest(String title, String description,
                                     List<String> requiredSkills, List<String> preferredSkills,
                                     Integer hoursPerWeek, String compensationType,
                                     boolean beginnerFriendly, Integer maxApplicants) {
    }
}
