package com.researchmatch.controllers;

import com.researchmatch.models.Application;

/**
 * Read-only view model for one card on the professor's recruitment board.
 *
 * <p>The {@link Application} row only carries ids, which is useless to a professor deciding whom to
 * shortlist. This record resolves the applicant's name and the opportunity title once, in the controller,
 * so the template renders plain text and performs no lookups of its own.
 *
 * <p>{@code studentName} / {@code opportunityTitle} are {@code null} when the referenced record is missing or
 * blank; the template then falls back to the id so a dangling row is still identifiable.
 */
public record BoardCardView(Application application, String studentName, String opportunityTitle) {
}
