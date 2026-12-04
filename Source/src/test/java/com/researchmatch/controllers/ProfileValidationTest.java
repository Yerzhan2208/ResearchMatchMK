package com.researchmatch.controllers;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit coverage for the rules behind issues #43 and #48 (the HTTP behaviour is covered separately). */
class ProfileValidationTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "ada@example.com",
            "mei-ling.ho@my.cityu.edu.hk",
            "a@b.co",
            "  padded@example.com  ",
            "x.y+z@sub.example.org"
    })
    void acceptsWellFormedAddresses(String email) {
        assertThat(ProfileValidation.isValidEmail(email)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "not-an-email",
            "",
            "   ",
            "missing-domain@",
            "@missing-local.com",
            "no-dot@localhost",
            "two@at@example.com",
            "spaces in@example.com",
            "trailing-dot@example.com."
    })
    void rejectsMalformedAddresses(String email) {
        assertThat(ProfileValidation.isValidEmail(email)).isFalse();
    }

    @Test
    void treatsNullEmailAsInvalid() {
        assertThat(ProfileValidation.isValidEmail(null)).isFalse();
    }

    @Test
    void rejectsAnAddressLongerThanTheFieldAllows() {
        String tooLong = "a".repeat(ProfileValidation.MAX_TEXT_LENGTH) + "@example.com";
        assertThat(ProfileValidation.isValidEmail(tooLong)).isFalse();
    }

    @Test
    void aFieldThatWasNotSubmittedIsNotABlankSubmission() {
        Map<String, String> fields = new HashMap<>();
        assertThat(ProfileValidation.isBlankSubmission(fields, "academicYear")).isFalse();
        assertThat(ProfileValidation.isBlankSubmission(null, "academicYear")).isFalse();
    }

    @Test
    void aSubmittedEmptyOrWhitespaceFieldIsBlank() {
        Map<String, String> fields = new HashMap<>();
        fields.put("academicYear", "");
        fields.put("hoursPerWeek", "   ");
        fields.put("name", "Ada");
        assertThat(ProfileValidation.isBlankSubmission(fields, "academicYear")).isTrue();
        assertThat(ProfileValidation.isBlankSubmission(fields, "hoursPerWeek")).isTrue();
        assertThat(ProfileValidation.isBlankSubmission(fields, "name")).isFalse();
    }

    @Test
    void aSubmittedNullValueIsBlank() {
        Map<String, String> fields = new HashMap<>();
        fields.put("academicYear", null);
        assertThat(ProfileValidation.isBlankSubmission(fields, "academicYear")).isTrue();
    }
}
