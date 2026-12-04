package com.researchmatch.controllers;

import com.researchmatch.config.DataSeeder;
import com.researchmatch.models.FacultyProfile;
import com.researchmatch.models.Opportunity;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.repository.FacultyRepository;
import com.researchmatch.repository.OpportunityRepository;
import com.researchmatch.repository.StudentRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.SessionScope;

import java.util.LinkedHashSet;
import java.util.List;

/**
 * Session-scoped "Demo Role Switcher" state for the web UI.
 *
 * <p>There is deliberately no authentication (see the project brief): a single demo visitor can flip between
 * the <em>student</em> and <em>professor</em> views. This component remembers the chosen role and the resolved
 * demo student/faculty ids for the browser session. It holds no business rules; it only resolves and caches
 * identities so controllers stay thin. The selected view gates the professor dashboard and candidate API;
 * it is demo navigation state, not authentication.
 */
@Component
@SessionScope
public class DemoRoleSession {

    /** The two demo roles. */
    public enum Role {
        STUDENT,
        PROFESSOR
    }

    /**
     * E-mail of the demo student the role switcher resolves.
     *
     * <p>This is {@code DataSeeder}'s seeded "Mei-Ling Ho"; the seeder's own constant is the single source of
     * truth. It used to be a separate {@code demo.student@researchmatch.local} literal, so the switcher created a
     * second student that was not the seeded one and copied that student's GitHub handle (issue #41).
     */
    public static final String DEMO_STUDENT_EMAIL = DataSeeder.DEMO_STUDENT_EMAIL;

    /** Fallback display name, used only when the seeder has not created the demo student. */
    static final String DEMO_STUDENT_NAME = "Mei-Ling Ho";

    private final StudentRepository studentRepository;
    private final FacultyRepository facultyRepository;
    private final OpportunityRepository opportunityRepository;

    private Role role = Role.STUDENT;
    private Long studentId;
    private Long facultyId;

    public DemoRoleSession(StudentRepository studentRepository,
                           FacultyRepository facultyRepository,
                           OpportunityRepository opportunityRepository) {
        this.studentRepository = studentRepository;
        this.facultyRepository = facultyRepository;
        this.opportunityRepository = opportunityRepository;
    }

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        if (role != null) {
            this.role = role;
        }
    }

    /** True when the current demo view is the student's. */
    public boolean isStudentView() {
        return role == Role.STUDENT;
    }

    /**
     * Resolves (and lazily creates) the demo student for this session.
     *
     * <p>Never touches privacy: a freshly created demo student keeps {@code searchableByFaculty == false}
     * from the entity default. Returns {@code null} only if persistence is unavailable.
     */
    public StudentProfile currentStudent() {
        if (studentId == null) {
            StudentProfile student = studentRepository.findByEmail(DEMO_STUDENT_EMAIL)
                    .orElseGet(this::createDemoStudent);
            if (student != null) {
                studentId = student.getId();
            }
        }
        if (studentId == null) {
            return null;
        }
        return studentRepository.findById(studentId).orElse(null);
    }

    private StudentProfile createDemoStudent() {
        StudentProfile student = new StudentProfile();
        // Fallback only: DataSeeder normally creates this student at startup, so this runs on an empty database.
        student.setName(DEMO_STUDENT_NAME);
        student.setEmail(DEMO_STUDENT_EMAIL);
        student.setMajor("Computer Science");
        student.setAcademicYear(3);
        student.setHoursPerWeek(10);
        // Deliberately no GitHub handle: an account name is evidence provenance, and the demo student must not
        // claim a real person's account. A student sets their own on the profile page (issue #41).
        student.setGithubUsername(null);
        // Realistic interests + claimed skills so the discovery feed produces non-zero, meaningful scores
        // (issue #20). These are the student's own claims, not verified evidence, so evidence scoring stays
        // honest — verified skills only come from a real external lookup.
        student.setInterests(new LinkedHashSet<>(List.of("Machine Learning", "Natural Language Processing",
                "Data Mining")));
        student.setClaimedSkills(new LinkedHashSet<>(List.of("Python", "SQL")));
        // Privacy rule: the entity default (false) is intentionally left untouched.
        return studentRepository.save(student);
    }

    /**
     * Resolves the demo faculty for this session.
     *
     * <p>Honours the faculty chosen in the demo switcher, falling back to the lowest-id faculty (and then to the
     * lowest-id opportunity's faculty) when nothing has been selected or the selected faculty has vanished
     * (issue #45). This is navigation state, not authentication: it decides which professor's board is shown,
     * never what a caller is allowed to do.
     */
    public FacultyProfile currentFaculty() {
        if (facultyId == null) {
            facultyId = resolveFacultyId();
        }
        if (facultyId == null) {
            return null;
        }
        return facultyRepository.findById(facultyId).orElse(null);
    }

    /**
     * Selects which seeded professor the professor view represents.
     *
     * @param id faculty id to show, or {@code null} to go back to the default lowest-id faculty
     * @throws com.researchmatch.config.ResourceNotFoundException if no faculty has that id
     */
    public void selectFaculty(Long id) {
        if (id == null) {
            facultyId = null;
            return;
        }
        if (!facultyRepository.existsById(id)) {
            throw new com.researchmatch.config.ResourceNotFoundException("No faculty with id " + id);
        }
        facultyId = id;
    }

    /** The faculty ids offered by the demo switcher, lowest id first; never null. */
    public List<FacultyProfile> availableFaculties() {
        List<FacultyProfile> faculties = facultyRepository.findAll();
        return faculties == null ? List.of() : faculties;
    }

    private Long resolveFacultyId() {
        List<FacultyProfile> faculties = facultyRepository.findAll();
        if (faculties != null && !faculties.isEmpty()) {
            return faculties.get(0).getId();
        }
        List<Opportunity> opportunities = opportunityRepository.findAll();
        if (opportunities != null && !opportunities.isEmpty()) {
            return opportunities.get(0).getFacultyId();
        }
        return null;
    }

    public Long getStudentId() {
        return studentId;
    }

    public Long getFacultyId() {
        return facultyId;
    }
}
