package com.researchmatch.controllers;

import com.researchmatch.models.StudentProfile;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;

/**
 * Skill presentation helpers for the professor's candidate list.
 *
 * <p>The candidate filter searches a student's <em>claimed</em> and <em>verified</em> skills (issue #49). The
 * rendered card must show the same skills, otherwise a candidate can match a query with a skill the card never
 * displays. Verified skills only come from evidence import, which the demo cannot produce for seeded students, so
 * showing verified-only made the badges - and therefore the search - appear broken.
 *
 * <p>Both helpers work on <em>snapshots</em>: {@code discoverCandidates} returns JPA-managed entities, and handing
 * the template the live {@code Set<String>} fields would leave lazy collections to render outside the session.
 */
final class CandidateSkillSearch {

    private CandidateSkillSearch() {
    }

    /** Skills to show on a card: claimed first, then verified; null-safe, blank-free, order-preserving, no duplicates. */
    static List<String> displaySkills(StudentProfile candidate) {
        if (candidate == null) {
            return List.of();
        }
        List<String> skills = new ArrayList<>();
        addSkills(skills, candidate.getClaimedSkills());
        addSkills(skills, candidate.getVerifiedSkills());
        return List.copyOf(skills);
    }

    /** True when any claimed or verified skill contains {@code needle} (already lower-cased). Null-safe. */
    static boolean matchesSkill(StudentProfile candidate, String needle) {
        if (candidate == null || needle == null) {
            return false;
        }
        return containsSkill(candidate.getClaimedSkills(), needle)
                || containsSkill(candidate.getVerifiedSkills(), needle);
    }

    private static void addSkills(List<String> target, Collection<String> source) {
        if (source == null) {
            return;
        }
        for (String skill : source) {
            if (skill != null && !skill.isBlank() && !target.contains(skill)) {
                target.add(skill);
            }
        }
    }

    private static boolean containsSkill(Collection<String> skills, String needle) {
        if (skills == null) {
            return false;
        }
        for (String skill : skills) {
            if (skill != null && skill.toLowerCase(Locale.ROOT).contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
