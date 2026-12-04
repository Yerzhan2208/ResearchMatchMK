package com.researchmatch.controllers;

import com.researchmatch.config.DuplicateEntityException;
import com.researchmatch.config.ResearchMatchException;
import com.researchmatch.config.ResourceNotFoundException;
import com.researchmatch.factory.OpportunityBuilder;
import com.researchmatch.matching.BalancedMatchStrategy;
import com.researchmatch.matching.BeginnerFriendlyStrategy;
import com.researchmatch.matching.SkillStrictStrategy;
import com.researchmatch.models.Application;
import com.researchmatch.models.FacultyProfile;
import com.researchmatch.models.MatchResult;
import com.researchmatch.models.Opportunity;
import com.researchmatch.models.SkillEvidence;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.repository.ApplicationRepository;
import com.researchmatch.repository.StudentRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Member 4 web controller: renders the Thymeleaf views and delegates every action to {@link ResearchMatchFacade}.
 *
 * <p>Controllers stay thin — they validate at the HTTP edge, translate exceptions into flash messages and
 * redirects, and never touch {@code matching}, {@code pipeline} or repositories directly (the one exception is
 * a read-only {@link ApplicationRepository} used purely to render the professor's pipeline board, which needs
 * applications across many opportunities the per-student facade method cannot provide).
 */
@Controller
@RequestMapping("/")
public class WebController {

    /** All strategies offered in the discovery-feed ranking selector. */
    static final List<String> STRATEGIES = List.of(
            BalancedMatchStrategy.NAME, BeginnerFriendlyStrategy.NAME, SkillStrictStrategy.NAME);

    private final ResearchMatchFacade facade;
    private final DemoRoleSession session;
    private final ApplicationRepository applicationRepository;
    private final StudentRepository studentRepository;

    public WebController(ResearchMatchFacade facade,
                         DemoRoleSession session,
                         ApplicationRepository applicationRepository,
                         StudentRepository studentRepository) {
        this.facade = facade;
        this.session = session;
        this.applicationRepository = applicationRepository;
        this.studentRepository = studentRepository;
    }

    // ---------------------------------------------------------------- shared

    private void commonAttributes(Model model) {
        model.addAttribute("role", session.getRole());
        model.addAttribute("isStudentView", session.isStudentView());
        FacultyProfile faculty = session.currentFaculty();
        model.addAttribute("currentFaculty", faculty);
        // Lets the demo switcher offer every seeded professor, not just the default one (issue #45).
        model.addAttribute("faculties", session.availableFaculties());
        StudentProfile student = session.currentStudent();
        model.addAttribute("currentStudent", student);
    }

    // ---------------------------------------------------------------- landing + role switch

    @GetMapping
    public String home(RedirectAttributes redirect) {
        if (session.isStudentView()) {
            return "redirect:/discover";
        }
        return "redirect:/professor";
    }

    /** One-click demo role switcher. */
    @PostMapping("/switch-role")
    public String switchRole(@RequestParam("role") String role, RedirectAttributes redirect) {
        DemoRoleSession.Role target;
        try {
            target = DemoRoleSession.Role.valueOf(role == null ? "" : role.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("errorMessage", "Unknown role: " + role);
            return "redirect:/";
        }
        session.setRole(target);
        redirect.addFlashAttribute("infoMessage",
                "Switched to the " + (target == DemoRoleSession.Role.STUDENT ? "student" : "professor") + " view.");
        return target == DemoRoleSession.Role.STUDENT ? "redirect:/discover" : "redirect:/professor";
    }

    /**
     * Picks which seeded professor the professor view represents (issue #45).
     *
     * <p>Selecting a professor also switches to the professor view, since a faculty choice is meaningless in the
     * student view.
     */
    @PostMapping("/switch-faculty")
    public String switchFaculty(@RequestParam(value = "facultyId", required = false) Long facultyId,
                                RedirectAttributes redirect) {
        try {
            session.selectFaculty(facultyId);
        } catch (ResearchMatchException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
            return "redirect:/";
        }
        session.setRole(DemoRoleSession.Role.PROFESSOR);
        redirect.addFlashAttribute("infoMessage", "Switched professor view.");
        return "redirect:/professor";
    }

    // ---------------------------------------------------------------- student: discovery feed

    @GetMapping("/discover")
    public String discover(@RequestParam(value = "strategy", required = false) String strategy,
                           Model model) {
        commonAttributes(model);
        model.addAttribute("strategy", effectiveStrategy(strategy));
        model.addAttribute("strategies", STRATEGIES);

        StudentProfile student = session.currentStudent();
        List<OpportunityMatchView> feed = new ArrayList<>();
        String feedError = null;
        if (student == null) {
            feedError = "No demo student is available.";
        } else {
            try {
                List<MatchResult> ranked = facade.recommendIncludingIneligible(student.getId(), strategy);
                for (MatchResult match : ranked) {
                    Opportunity opportunity = safeOpportunity(match.getOpportunityId());
                    if (opportunity != null) {
                        feed.add(new OpportunityMatchView(match, opportunity));
                    }
                }
            } catch (ResearchMatchException e) {
                // Expected domain failure: surface it as an empty error state.
                feedError = e.getMessage();
            }
        }
        model.addAttribute("feed", feed);
        model.addAttribute("feedError", feedError);
        List<Application> apps = applicationsForCurrentStudent(student);
        model.addAttribute("applications", applicationViews(apps));
        model.addAttribute("appliedOpportunityIds", appliedOpportunityIds(apps));
        return "discover";
    }

    @PostMapping("/apply")
    public String apply(@RequestParam(value = "opportunityId", required = false) Long opportunityId,
                        @RequestParam(value = "statement", required = false) String statement,
                        RedirectAttributes redirect) {
        if (!session.isStudentView()) {
            // Issue #58: applying is a student action; the professor view must not apply as the student.
            redirect.addFlashAttribute("errorMessage", "Switch to the student view to apply to an opportunity.");
            return "redirect:/professor";
        }
        StudentProfile student = session.currentStudent();
        if (student == null) {
            redirect.addFlashAttribute("errorMessage", "No demo student is available to apply.");
            return "redirect:/discover";
        }
        if (opportunityId == null) {
            redirect.addFlashAttribute("errorMessage", "Please choose an opportunity to apply to.");
            return "redirect:/discover";
        }
        if (statement == null || statement.isBlank()) {
            redirect.addFlashAttribute("errorMessage", "A short statement is required to apply.");
            return "redirect:/discover";
        }
        if (statement.length() > 4000) {
            redirect.addFlashAttribute("errorMessage", "Your statement must be 4000 characters or fewer.");
            return "redirect:/discover";
        }
        try {
            facade.submitApplication(student.getId(), opportunityId, statement.trim());
            redirect.addFlashAttribute("successMessage", "Application submitted.");
        } catch (ResearchMatchException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/discover";
    }

    // ---------------------------------------------------------------- student: profile

    @GetMapping("/profile")
    public String profile(Model model) {
        commonAttributes(model);
        StudentProfile student = session.currentStudent();
        if (student != null) {
            model.addAttribute("evidence", facade.evidenceFor(student.getId()));
        } else {
            model.addAttribute("evidence", List.of());
        }
        model.addAttribute("importSources", facade.importSources());
        return "profile";
    }

    @PostMapping("/profile")
    public String saveProfile(@RequestParam(value = "name", required = false) String name,
                              @RequestParam(value = "email", required = false) String email,
                              @RequestParam(value = "major", required = false) String major,
                              @RequestParam(value = "academicYear", required = false) Integer academicYear,
                              @RequestParam(value = "hoursPerWeek", required = false) Integer hoursPerWeek,
                              @RequestParam(value = "githubUsername", required = false) String githubUsername,
                              @RequestParam(value = "interests", required = false) String interests,
                              @RequestParam(value = "claimedSkills", required = false) String claimedSkills,
                              @RequestParam(value = "searchableByFaculty", required = false)
                              Boolean searchableByFaculty,
                              @RequestParam Map<String, String> submittedFields,
                              RedirectAttributes redirect) {
        if (!session.isStudentView()) {
            // Issue #58: the stored profile belongs to the student; the professor view must not rewrite it.
            redirect.addFlashAttribute("errorMessage", "Switch to the student view to edit a profile.");
            return "redirect:/professor";
        }
        StudentProfile existing = session.currentStudent();
        if (existing == null) {
            redirect.addFlashAttribute("errorMessage", "No demo student is available to edit.");
            return "redirect:/profile";
        }
        // Validate before touching the entity: a rejected save must leave everything else in the form alone.
        if (email != null && !ProfileValidation.isValidEmail(email)) {
            redirect.addFlashAttribute("errorMessage", "That e-mail address is not valid: " + email.trim());
            return "redirect:/profile";
        }
        if (name != null && name.trim().length() > ProfileValidation.MAX_TEXT_LENGTH) {
            // Reject here so the database column limit never decides and the message names the real field
            // (issue #59).
            redirect.addFlashAttribute("errorMessage",
                    "That name is too long (at most " + ProfileValidation.MAX_TEXT_LENGTH + " characters).");
            return "redirect:/profile";
        }
        boolean yearSubmitted = submittedFields.containsKey("academicYear")
                && !ProfileValidation.isBlankSubmission(submittedFields, "academicYear");
        boolean hoursSubmitted = submittedFields.containsKey("hoursPerWeek")
                && !ProfileValidation.isBlankSubmission(submittedFields, "hoursPerWeek");
        try {
            facade.updateStudentProfile(existing.getId(), profile -> {
                if (name != null) profile.setName(name);
                if (email != null) profile.setEmail(email);
                if (major != null) profile.setMajor(major);
                // A blank box means "unchanged", not "clear this" (issue #48).
                if (yearSubmitted) profile.setAcademicYear(academicYear);
                if (hoursSubmitted) profile.setHoursPerWeek(hoursPerWeek);
                if (githubUsername != null) profile.setGithubUsername(githubUsername);
                if (interests != null) profile.setInterests(splitCsvSet(interests));
                if (claimedSkills != null) profile.setClaimedSkills(splitCsvSet(claimedSkills));
                if (searchableByFaculty != null) profile.setSearchableByFaculty(searchableByFaculty);
            });
            redirect.addFlashAttribute("successMessage", "Profile saved.");
        } catch (DuplicateEntityException e) {
            redirect.addFlashAttribute("errorMessage", "That e-mail is already registered to another student.");
        } catch (DataIntegrityViolationException e) {
            // The pre-save lookup cannot see a concurrent writer; the database constraint still can. Only the
            // unique-e-mail constraint deserves that message (issue #59); anything else is a different fault.
            if (ProfileValidation.isDuplicateEmailFailure(e)) {
                redirect.addFlashAttribute("errorMessage", "That e-mail is already registered to another student.");
            } else {
                redirect.addFlashAttribute("errorMessage",
                        "The profile could not be saved: one of the values is too long or invalid.");
            }
        } catch (ResearchMatchException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/profile";
    }

    /**
     * Imports skills for the current demo student. The handle is no longer typed in the UI: it is taken from
     * the student's own saved profile, so a student can only import evidence for an account they own.
     */
    @PostMapping("/profile/import")
    public String importSkills(@RequestParam(value = "source", required = false) String source,
                               RedirectAttributes redirect) {
        if (!session.isStudentView()) {
            // Issue #58: skills belong to the student; the professor view must not import on their behalf.
            redirect.addFlashAttribute("errorMessage",
                    "Switch to the student view to import skills into a profile.");
            return "redirect:/professor";
        }
        StudentProfile student = session.currentStudent();
        if (student == null) {
            redirect.addFlashAttribute("errorMessage", "No demo student is available for import.");
            return "redirect:/profile";
        }
        String handle = student.getGithubUsername();
        if (handle == null || handle.isBlank()) {
            redirect.addFlashAttribute("infoMessage",
                    "Save a GitHub username on your profile before importing skills.");
            return "redirect:/profile";
        }
        try {
            List<SkillEvidence> imported = facade.importSkills(student.getId(), source, handle);
            if (imported.isEmpty()) {
                redirect.addFlashAttribute("infoMessage", "No skills were found for " + handle + ".");
            } else {
                redirect.addFlashAttribute("successMessage", imported.size() + " skill(s) imported.");
            }
        } catch (ResearchMatchException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/profile";
    }

    // ---------------------------------------------------------------- professor dashboard

    @GetMapping("/professor")
    public String professor(@RequestParam(value = "q", required = false) String q, Model model) {
        if (session.isStudentView()) {
            return "redirect:/discover";
        }
        commonAttributes(model);
        FacultyProfile faculty = session.currentFaculty();
        List<Opportunity> opportunities = faculty == null ? List.of() : facade.opportunitiesForFaculty(faculty.getId());
        model.addAttribute("opportunities", opportunities);
        model.addAttribute("compensationTypes", List.of("VOLUNTEER", "CREDIT", "PAID"));

        List<StudentProfile> candidates = List.of();
        String candidateError = null;
        if (faculty != null) {
            try {
                candidates = filterCandidates(facade.discoverCandidates(faculty.getId()), q);
            } catch (ResearchMatchException e) {
                candidateError = e.getMessage();
            }
        }
        model.addAttribute("candidates", candidates);
        model.addAttribute("candidateSkills", candidateSkillMap(candidates));
        model.addAttribute("candidateError", candidateError);
        model.addAttribute("candidateQuery", q == null ? "" : q.trim());
        model.addAttribute("board", pipelineBoard(opportunities));
        return "professor";
    }

    /** Snapshot of each candidate's display skills, keyed by student id, for rendering outside the JPA session. */
    private static Map<Long, List<String>> candidateSkillMap(List<StudentProfile> candidates) {
        Map<Long, List<String>> skills = new LinkedHashMap<>();
        if (candidates == null) {
            return skills;
        }
        for (StudentProfile candidate : candidates) {
            if (candidate != null && candidate.getId() != null) {
                skills.put(candidate.getId(), CandidateSkillSearch.displaySkills(candidate));
            }
        }
        return skills;
    }

    @PostMapping("/opportunities")
    public String createOpportunity(@RequestParam(value = "title", required = false) String title,
                                    @RequestParam(value = "description", required = false) String description,
                                    @RequestParam(value = "requiredSkills", required = false) String requiredSkills,
                                    @RequestParam(value = "preferredSkills", required = false) String preferredSkills,
                                    @RequestParam(value = "hoursPerWeek", required = false) Integer hoursPerWeek,
                                    @RequestParam(value = "compensationType", required = false) String compensationType,
                                    @RequestParam(value = "beginnerFriendly", required = false, defaultValue = "false")
                                    boolean beginnerFriendly,
                                    @RequestParam(value = "maxApplicants", required = false) Integer maxApplicants,
                                    RedirectAttributes redirect) {
        FacultyProfile faculty = session.currentFaculty();
        if (faculty == null) {
            redirect.addFlashAttribute("errorMessage", "No demo faculty is available to post opportunities.");
            return "redirect:/professor";
        }
        try {
            Opportunity opportunity = new OpportunityBuilder()
                    .facultyId(faculty.getId())
                    .title(title)
                    .description(description)
                    .requiredSkills(splitCsv(requiredSkills))
                    .preferredSkills(splitCsv(preferredSkills))
                    .hoursPerWeek(hoursPerWeek)
                    .compensationType(compensationType)
                    .beginnerFriendly(beginnerFriendly)
                    .maxApplicants(maxApplicants)
                    .build();
            facade.saveOpportunity(opportunity);
            redirect.addFlashAttribute("successMessage", "Opportunity published.");
        } catch (ResearchMatchException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/professor";
    }

    @PostMapping("/applications/{id}/transition")
    public String transitionApplication(
            @org.springframework.web.bind.annotation.PathVariable("id") Long applicationId,
            @RequestParam("action") String action,
            RedirectAttributes redirect) {
        // Hiring moves are a professor action; a student session has no faculty id to act with (issue #38).
        FacultyProfile actingFaculty = session.isStudentView() ? null : session.currentFaculty();
        Long actingFacultyId = actingFaculty == null ? null : actingFaculty.getId();
        try {
            switch (action == null ? "" : action.trim().toLowerCase()) {
                case "shortlist" -> facade.shortlist(applicationId, actingFacultyId);
                case "interview" -> facade.scheduleInterview(applicationId, actingFacultyId);
                case "accept" -> facade.accept(applicationId, actingFacultyId);
                case "reject" -> facade.reject(applicationId, actingFacultyId);
                default -> throw new com.researchmatch.config.InvalidRequestException(
                        "Unknown transition: " + action);
            }
            redirect.addFlashAttribute("successMessage", "Application updated.");
        } catch (ResearchMatchException e) {
            redirect.addFlashAttribute("errorMessage", e.getMessage());
        }
        return "redirect:/professor";
    }

    // ---------------------------------------------------------------- helpers

    private String effectiveStrategy(String strategy) {
        if (strategy == null || strategy.isBlank()) {
            return BalancedMatchStrategy.NAME;
        }
        String trimmed = strategy.trim();
        return STRATEGIES.contains(trimmed) ? trimmed : BalancedMatchStrategy.NAME;
    }

    private Opportunity safeOpportunity(Long opportunityId) {
        if (opportunityId == null) {
            return null;
        }
        try {
            return facade.getOpportunity(opportunityId);
        } catch (ResourceNotFoundException e) {
            return null;
        }
    }

    private List<Application> applicationsForCurrentStudent(StudentProfile student) {
        if (student == null) {
            return List.of();
        }
        return facade.applicationsForStudent(student.getId());
    }

    private List<ApplicationView> applicationViews(List<Application> applications) {
        List<ApplicationView> views = new ArrayList<>();
        if (applications == null) {
            return views;
        }
        for (Application app : applications) {
            if (app == null) {
                continue;
            }
            Opportunity op = safeOpportunity(app.getOpportunityId());
            String title = (op != null && op.getTitle() != null && !op.getTitle().isBlank())
                    ? op.getTitle() : null;
            views.add(new ApplicationView(app, title));
        }
        return views;
    }

    private java.util.Set<Long> appliedOpportunityIds(List<Application> applications) {
        java.util.Set<Long> ids = new java.util.LinkedHashSet<>();
        if (applications != null) {
            for (Application app : applications) {
                if (app != null && app.getOpportunityId() != null) {
                    ids.add(app.getOpportunityId());
                }
            }
        }
        return ids;
    }

    private static List<StudentProfile> filterCandidates(List<StudentProfile> candidates, String q) {
        if (q == null || q.isBlank() || candidates == null) {
            return candidates == null ? List.of() : candidates;
        }
        String needle = q.trim().toLowerCase();
        List<StudentProfile> filtered = new ArrayList<>();
        for (StudentProfile c : candidates) {
            if (c == null) {
                continue;
            }
            boolean nameMatch = c.getName() != null && c.getName().toLowerCase().contains(needle);
            boolean skillMatch = hasSkillContaining(c, needle);
            if (nameMatch || skillMatch) {
                filtered.add(c);
            }
        }
        return filtered;
    }

    /**
     * True when the candidate's name or any of their <em>claimed or verified</em> skills contains the query.
     *
     * <p>Delegates to {@link CandidateSkillSearch#matchesSkill}; see that class for why claimed skills are
     * searched (issue #49).
     */
    private static boolean hasSkillContaining(StudentProfile c, String needle) {
        return CandidateSkillSearch.matchesSkill(c, needle);
    }

    /**
     * Builds the professor's pipeline board: one column per {@link Application.Status}, each holding the
     * applications of the faculty's opportunities. Pure presentation grouping; no state rules here.
     *
     * <p>Each row is resolved into a {@link BoardCardView} so the template can show the applicant's name and the
     * opportunity title instead of raw ids (issue #44). Names come from one lookup per distinct student, and the
     * opportunity titles are reused from the list already loaded for the page - no per-card repository calls.
     */
    private Map<String, List<BoardCardView>> pipelineBoard(List<Opportunity> opportunities) {
        Map<String, List<BoardCardView>> board = new LinkedHashMap<>();
        for (Application.Status status : Application.Status.values()) {
            board.put(status.name(), new ArrayList<>());
        }
        if (opportunities == null || opportunities.isEmpty()) {
            return board;
        }
        Map<Long, String> studentNames = new LinkedHashMap<>();
        for (Opportunity opportunity : opportunities) {
            if (opportunity == null || opportunity.getId() == null) {
                continue;
            }
            List<Application> applications = applicationRepository.findByOpportunityId(opportunity.getId());
            if (applications == null) {
                continue;
            }
            String opportunityTitle = blankToNull(opportunity.getTitle());
            for (Application application : applications) {
                if (application == null || application.getStatus() == null) {
                    continue;
                }
                String studentName = studentNames.computeIfAbsent(application.getStudentId(),
                        id -> studentNameById(id));
                board.get(application.getStatus().name())
                        .add(new BoardCardView(application, studentName, opportunityTitle));
            }
        }
        return board;
    }

    /** Resolves a student's display name for a board card; {@code null} keeps the template on its id fallback. */
    private String studentNameById(Long studentId) {
        if (studentId == null) {
            return null;
        }
        try {
            return facade.findStudent(studentId)
                    .map(StudentProfile::getName)
                    .map(name -> blankToNull(name))
                    .orElse(null);
        } catch (ResearchMatchException e) {
            // A dangling applicant id must not break the whole dashboard; the card falls back to the id.
            return null;
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static List<String> splitCsv(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return Arrays.stream(value.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    private static java.util.Set<String> splitCsvSet(String value) {
        return new java.util.LinkedHashSet<>(splitCsv(value));
    }

    /** Exposed for tests / templates that need the strategy label list. */
    public static List<String> strategies() {
        return STRATEGIES;
    }
}
