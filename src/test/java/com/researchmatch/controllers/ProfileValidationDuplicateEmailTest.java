package com.researchmatch.controllers;

import com.researchmatch.config.DuplicateEntityException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;

/** Issue #59: a constraint failure must only be reported as "e-mail already registered" when it really is. */
class ProfileValidationDuplicateEmailTest {

    @Test
    void duplicateEntityExceptionIsAlwaysTheEmailRule() {
        assertThat(ProfileValidation.isDuplicateEmailFailure(new DuplicateEntityException("dup"))).isTrue();
    }

    @Test
    void integrityViolationNamingTheEmailConstraintIsADuplicateEmail() {
        DataIntegrityViolationException exception = new DataIntegrityViolationException("could not execute statement",
                new RuntimeException("Unique index or primary key violation: "
                        + "\"PUBLIC.CONSTRAINT_INDEX_8 ON PUBLIC.STUDENT_PROFILES(EMAIL NULLS FIRST)\""));

        assertThat(ProfileValidation.isDuplicateEmailFailure(exception)).isTrue();
    }

    @Test
    void integrityViolationFromAnotherColumnIsNotADuplicateEmail() {
        DataIntegrityViolationException exception = new DataIntegrityViolationException("could not execute statement",
                new RuntimeException("Value too long for column \"NAME CHARACTER VARYING(255)\": "
                        + "'XXXXXXXX' (22001)"));

        assertThat(ProfileValidation.isDuplicateEmailFailure(exception)).isFalse();
    }

    @Test
    void integrityViolationWithNoCauseChainIsNotADuplicateEmail() {
        assertThat(ProfileValidation.isDuplicateEmailFailure(new DataIntegrityViolationException("boom"))).isFalse();
    }
}
