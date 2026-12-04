package com.researchmatch.controllers;

import com.researchmatch.config.DuplicateEntityException;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.Locale;
import java.util.Map;

/**
 * Server-side checks for the profile form (issues #43 and #48).
 *
 * <p>The template marks e-mail {@code type="email" required} and bounds the numeric fields, but that is
 * client-side only: the server used to save whatever was posted. A duplicate address then reached H2 and
 * surfaced as a 500, and a blank number overwrote the stored value with {@code null}.
 *
 * <p>This class holds the two rules as pure functions so the controllers stay thin and the rules are testable
 * without an HTTP round trip.
 */
final class ProfileValidation {

    /** Deliberately permissive: one {@code @} with a non-empty local part and a dotted domain. */
    private static final String EMAIL_PATTERN = "^[^@\\s]+@[^@\\s.]+(\\.[^@\\s.]+)+$";

    /** Upper bound matching the free-text fields in the template. */
    static final int MAX_TEXT_LENGTH = 200;

    private ProfileValidation() {
    }

    /**
     * True when a persistence failure is the unique-e-mail constraint.
     *
     * <p>Issue #59: the controller used to report <em>every</em> {@link DataIntegrityViolationException} as
     * "that e-mail is already registered", so a too-long name (rejected by the {@code NAME} column) told the
     * student their address was taken. Only a failure whose cause chain names the e-mail column qualifies;
     * anything else is surfaced honestly.
     */
    static boolean isDuplicateEmailFailure(Throwable failure) {
        if (failure instanceof DuplicateEntityException) {
            return true;
        }
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("student_profiles(email")) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    /**
     * True for a plausibly well-formed e-mail address. Not RFC-complete; it rejects the malformed input the
     * form lets through ({@code not-an-email}, missing domain, stray spaces) without policing valid addresses.
     */
    static boolean isValidEmail(String email) {
        return email != null && email.trim().matches(EMAIL_PATTERN) && email.trim().length() <= MAX_TEXT_LENGTH;
    }

    /**
     * True when a numeric form field was submitted but left blank.
     *
     * <p>A field that is absent was not part of this submission and keeps its stored value; a field present
     * with no content is the user clearing the box. {@code searchableByFaculty} already treats blank as "leave
     * it alone", and the numeric fields now follow the same rule instead of storing {@code null}.
     */
    static boolean isBlankSubmission(Map<String, String> submittedFields, String field) {
        if (submittedFields == null || !submittedFields.containsKey(field)) {
            return false;
        }
        String value = submittedFields.get(field);
        return value == null || value.isBlank();
    }
}
