package com.researchmatch.controllers;

import com.researchmatch.models.MatchResult;
import com.researchmatch.models.Opportunity;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class OpportunityMatchViewTest {

    private static Opportunity opportunity(Set<String> required, Set<String> preferred) {
        Opportunity opportunity = new Opportunity(10L, 3L, "NLP", "desc");
        opportunity.setRequiredSkills(required);
        opportunity.setPreferredSkills(preferred);
        return opportunity;
    }

    private static MatchResult match(Set<String> matched) {
        MatchResult match = new MatchResult(1L, 7L, 10L);
        match.setMatchedSkills(matched);
        return match;
    }

    @Test
    void countsMatchedSkillsCaseInsensitively() {
        // The engine reports matched skills in lower case; the opportunity keeps its display casing.
        OpportunityMatchView view = new OpportunityMatchView(
                match(Set.of("python", "nlp", "pandas")),
                opportunity(Set.of("Python"), Set.of("NLP", "Pandas")));

        assertThat(view.requirementsMet()).isEqualTo(3);
        assertThat(view.requirementsTotal()).isEqualTo(3);
    }

    @Test
    void countsPartialMatches() {
        OpportunityMatchView view = new OpportunityMatchView(
                match(Set.of("python")),
                opportunity(Set.of("Python"), Set.of("NLP", "Pandas")));

        assertThat(view.requirementsMet()).isEqualTo(1);
        assertThat(view.requirementsTotal()).isEqualTo(3);
    }

    @Test
    void skillListedAsRequiredAndPreferredCountsOnce() {
        OpportunityMatchView view = new OpportunityMatchView(
                match(Set.of("python")),
                opportunity(Set.of("Python"), Set.of(" python ", "NLP")));

        assertThat(view.requirementsTotal()).isEqualTo(2);
        assertThat(view.requirementsMet()).isEqualTo(1);
    }

    @Test
    void noListedSkillsGivesZeroOfZero() {
        OpportunityMatchView view = new OpportunityMatchView(match(Set.of("python")), opportunity(null, null));

        assertThat(view.requirementsTotal()).isZero();
        assertThat(view.requirementsMet()).isZero();
    }

    @Test
    void nullAndBlankEntriesAreIgnored() {
        Set<String> required = new LinkedHashSet<>();
        required.add(null);
        required.add("  ");
        required.add("Java");
        Set<String> matched = new LinkedHashSet<>();
        matched.add(null);
        matched.add("java");

        OpportunityMatchView view = new OpportunityMatchView(match(matched), opportunity(required, Set.of()));

        assertThat(view.requirementsTotal()).isEqualTo(1);
        assertThat(view.requirementsMet()).isEqualTo(1);
    }

    @Test
    void missingMatchOrOpportunityIsSafe() {
        assertThat(new OpportunityMatchView(null, opportunity(Set.of("Java"), Set.of())).requirementsMet())
                .isZero();
        assertThat(new OpportunityMatchView(match(Set.of("java")), null).requirementsTotal()).isZero();
        assertThat(new OpportunityMatchView(match(null), opportunity(Set.of("Java"), Set.of())).requirementsMet())
                .isZero();
    }
}
