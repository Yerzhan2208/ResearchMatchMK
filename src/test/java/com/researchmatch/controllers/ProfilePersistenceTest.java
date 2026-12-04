package com.researchmatch.controllers;

import com.researchmatch.models.SkillEvidence;
import com.researchmatch.config.DataSeeder;
import com.researchmatch.config.ResourceNotFoundException;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.repository.SkillEvidenceRepository;
import com.researchmatch.repository.StudentRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ProfilePersistenceTest {

    @Autowired private MockMvc mvc;
    @Autowired private StudentRepository students;
    @Autowired private SkillEvidenceRepository evidence;
    @Autowired private EntityManager entityManager;
    @Autowired private ResearchMatchFacade facade;

    @Test
    void savesPartialProfileWithoutOverwritingVerifiedSkillsOrImplicitlyChangingConsent() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/api/session").session(session)).andExpect(status().isOk());
        StudentProfile student = demoStudent();
        assertThat(student.isSearchableByFaculty()).isFalse();
        student.getVerifiedSkills().add("Java");
        flushAndClear();

        mvc.perform(post("/profile").session(session).param("searchableByFaculty", "true"))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();
        mvc.perform(post("/profile").session(session).param("major", "Data Science"))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();
        StudentProfile edited = demoStudent();
        assertThat(edited.getMajor()).isEqualTo("Data Science");
        assertThat(edited.getName()).isEqualTo(student.getName());
        assertThat(edited.getVerifiedSkills()).contains("Java");
        assertThat(edited.getHoursPerWeek()).isEqualTo(student.getHoursPerWeek());
        assertThat(edited.isSearchableByFaculty()).isTrue();

        mvc.perform(post("/profile").session(session).param("searchableByFaculty", "").param("hoursPerWeek", ""))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();
        assertThat(demoStudent().isSearchableByFaculty()).isTrue();
        // A blank numeric box means "unchanged", not "clear it" (issue #48).
        assertThat(demoStudent().getHoursPerWeek()).isEqualTo(student.getHoursPerWeek());

        mvc.perform(post("/profile").session(session).param("searchableByFaculty", "false"))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();
        assertThat(demoStudent().isSearchableByFaculty()).isFalse();
    }

    @Test
    void importsTheSameOfflineEvidenceWithoutCreatingNewRows() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/profile/import").session(session).param("source", "github"))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();
        Long studentId = demoStudent().getId();
        var firstImportIds = evidence.findByStudentId(studentId).stream().map(SkillEvidence::getId).toList();
        assertThat(firstImportIds).isNotEmpty();

        mvc.perform(post("/profile/import").session(session).param("source", "github"))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();
        var reimported = evidence.findByStudentId(studentId);
        assertThat(reimported).extracting(SkillEvidence::getId).containsExactlyInAnyOrderElementsOf(firstImportIds);
        assertThat(reimported).noneMatch(SkillEvidence::isVerifiedByStudent);
    }

    @Test
    void professorDashboardFollowsTheSelectedDemoRole() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(get("/professor").session(session)).andExpect(redirectedUrl("/discover"));
        mvc.perform(post("/switch-role").session(session).param("role", "professor"))
                .andExpect(redirectedUrl("/professor"));
        mvc.perform(get("/professor").session(session)).andExpect(status().isOk());
    }

    @Test
    void profilePatchRejectsMissingStudent() {
        assertThatThrownBy(() -> facade.updateStudentProfile(-1L, s -> s.setMajor("CS")))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    // ---------------------------------------------------------------- #43 / #48: profile validation

    /** Rejected duplicate: a flash error, no 5xx, and the stored profile is untouched. */
    @Test
    void postingAnotherStudentsEmailIsAFormErrorNotA500() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String seededEmail = demoStudent().getEmail();
        String beforeName = demoStudent().getName();

        mvc.perform(post("/profile").session(session)
                        .param("name", "Renamed")
                        .param("email", "arjun.patel@my.cityu.edu.hk"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attribute("errorMessage",
                        "That e-mail is already registered to another student."));

        // The test's own transaction is still open, so querying would see the rejected statement still pending
        // in the persistence context. Clear it to read what the database actually holds.
        entityManager.clear();
        StudentProfile after = students.findById(idOf(seededEmail)).orElseThrow();
        assertThat(after.getEmail()).isEqualTo(seededEmail);
        assertThat(after.getName()).isEqualTo(beforeName);
    }

    @Test
    void postingAFreeEmailSucceeds() throws Exception {
        MockHttpSession session = new MockHttpSession();
        Long id = demoStudent().getId();
        // A real address so the change does not leak into tests that rely on the seeded demo e-mail.
        mvc.perform(post("/profile").session(session).param("email", "ada.lovelace@cityu.edu.hk"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("successMessage"));
        entityManager.clear();
        assertThat(students.findById(id).orElseThrow().getEmail()).isEqualTo("ada.lovelace@cityu.edu.hk");
    }

    @Test
    void postingAMalformedEmailIsRejectedAndStoredEmailUnchanged() throws Exception {
        MockHttpSession session = new MockHttpSession();
        String before = demoStudent().getEmail();

        mvc.perform(post("/profile").session(session).param("email", "not-an-email"))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attribute("errorMessage", "That e-mail address is not valid: not-an-email"));
        flushAndClear();

        assertThat(demoStudent().getEmail()).isEqualTo(before);
    }

    @Test
    void blankYearAndHoursKeepTheStoredValues() throws Exception {
        MockHttpSession session = new MockHttpSession();
        StudentProfile before = demoStudent();
        int year = before.getAcademicYear();
        int hours = before.getHoursPerWeek();

        mvc.perform(post("/profile").session(session)
                        .param("academicYear", "")
                        .param("hoursPerWeek", "   "))
                .andExpect(redirectedUrl("/profile"))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();

        StudentProfile after = demoStudent();
        assertThat(after.getAcademicYear()).isEqualTo(year);
        assertThat(after.getHoursPerWeek()).isEqualTo(hours);
    }

    @Test
    void submittedYearStillUpdatesIt() throws Exception {
        MockHttpSession session = new MockHttpSession();

        mvc.perform(post("/profile").session(session).param("academicYear", "2"))
                .andExpect(flash().attributeExists("successMessage"));
        flushAndClear();

        assertThat(demoStudent().getAcademicYear()).isEqualTo(2);
    }

    @Test
    void demoStudentIsTheSeededStudentNotASecondCopy() throws Exception {
        // Issue #41: the switcher looked for demo.student@researchmatch.local while the seeder created
        // demo.student@cityu.edu.hk, so a second "Demo Student" appeared beside the seeded one.
        MockHttpSession session = new MockHttpSession();
        StudentProfile resolved = sessionScopedStudent(session);

        StudentProfile seeded = demoStudent();
        assertThat(resolved.getId()).isEqualTo(seeded.getId());
        assertThat(resolved.getEmail()).isEqualTo(DataSeeder.DEMO_STUDENT_EMAIL);
        assertThat(resolved.getName()).isEqualTo("Mei-Ling Ho");
        assertThat(students.findAll()).extracting(StudentProfile::getEmail)
                .doesNotContain("demo.student@researchmatch.local");
        assertThat(students.findAll()).filteredOn(s -> "Demo Student".equals(s.getName())).isEmpty();
        // A verified skill must be earned from a real lookup, never seeded as a credential.
        assertThat(seeded.getVerifiedSkills()).isEmpty();
    }

    /** The student the demo role switcher resolves for a given HTTP session. */
    private StudentProfile sessionScopedStudent(MockHttpSession session) throws Exception {
        mvc.perform(get("/api/session").session(session)).andExpect(status().isOk());
        String email = DemoRoleSession.DEMO_STUDENT_EMAIL;
        return students.findByEmail(email).orElseThrow();
    }

    private StudentProfile demoStudent() {
        return students.findByEmail(DemoRoleSession.DEMO_STUDENT_EMAIL).orElseThrow();
    }

    private Long idOf(String email) {
        return students.findByEmail(email).orElseThrow().getId();
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }
}
