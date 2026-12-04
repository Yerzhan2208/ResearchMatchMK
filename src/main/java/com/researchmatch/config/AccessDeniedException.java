package com.researchmatch.config;

/**
 * An operation the caller is not allowed to perform on this resource (HTTP 403).
 *
 * <p>Distinct from {@link InvalidRequestException} (the input was wrong) and {@link ResourceNotFoundException}
 * (the resource is missing): here the input and the resource are fine, but the actor lacks the role or the
 * ownership required. Introduced for the faculty-only recruitment transitions (issue #38).
 */
public class AccessDeniedException extends ResearchMatchException {

    private static final long serialVersionUID = 1L;

    public AccessDeniedException(String message) {
        super(message);
    }
}
