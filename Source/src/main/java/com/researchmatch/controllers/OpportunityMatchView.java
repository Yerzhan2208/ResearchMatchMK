package com.researchmatch.controllers;

import com.researchmatch.models.MatchResult;
import com.researchmatch.models.Opportunity;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Read-only view model that pairs a ranked {@link MatchResult} with the {@link Opportunity} it scores.
 *
 * <p>Lets Thymeleaf render the discovery feed without template logic: the facade supplies the score and the
 * explanation; this record just bundles them for the view layer, and counts how many of the opportunity's
 * listed skills the student meets so the fit score can be read as "Meets X of Y skill requirements".
 */
public record OpportunityMatchView(MatchResult match, Opportunity opportunity) {

    /** Distinct required and preferred skills the opportunity lists, compared case-insensitively. */
    public int requirementsTotal() {
        return listedSkills().size();
    }

    /** How many of the {@link #requirementsTotal() listed skills} appear in the match's matched skills. */
    public int requirementsMet() {
        Set<String> matched = match == null ? Set.of() : normalise(match.getMatchedSkills());
        return (int) listedSkills().stream().filter(matched::contains).count();
    }

    private Set<String> listedSkills() {
        if (opportunity == null) {
            return Set.of();
        }
        Set<String> listed = normalise(opportunity.getRequiredSkills());
        listed.addAll(normalise(opportunity.getPreferredSkills()));
        return listed;
    }

    private static Set<String> normalise(Set<String> skills) {
        Set<String> result = new LinkedHashSet<>();
        if (skills != null) {
            for (String skill : skills) {
                if (skill != null && !skill.isBlank()) {
                    result.add(skill.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        return result;
    }
}
