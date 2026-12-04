package com.researchmatch.matching;

import com.researchmatch.models.Opportunity;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.repository.SystemConfigManager;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Turns the student's skills against the opportunity's skill requirements into matched/missing skills and
 * adds an evidence bonus for skills that are backed by verified evidence.
 *
 * <p>Skill semantics (per the project contracts): a skill is <em>matched</em> when the student has it as
 * either a claimed or a verified skill, otherwise it is <em>missing</em>. Only verified skills (see
 * {@link MatchContext#verifiedSkillSet()}) earn the evidence bonus; claimed-only overlaps are counted as
 * matched but earn no bonus. Skill comparison is case-insensitive and ignores surrounding whitespace.
 *
 * <p>Two contributions are recorded via {@link MatchContext#addScore(String, double)}:
 * <ul>
 *   <li>{@link ScoringWeights#COVERAGE_LAYER}: {@code (1 - TIE_BREAK) * coverage}, where coverage is the
 *       share of required and preferred skills the student meets (see {@link #coverage}). Skipped when the
 *       opportunity lists no skills; {@link SemanticMatchHandler} records the fallback instead.</li>
 *   <li>{@link #LAYER}: the evidence bonus, {@link #BONUS_PER_VERIFIED_SKILL} per verified matched skill
 *       capped at {@link #MAX_BONUS}, normalised and scaled by {@code TIE_BREAK * evidenceWeight}.</li>
 * </ul>
 */
@Component
public class EvidenceScoreHandler extends AbstractMatchLayerHandler {

    public static final String LAYER = "evidence";

    /** Points awarded for each matched skill that is backed by verified evidence. */
    static final double BONUS_PER_VERIFIED_SKILL = 2.0;

    /** Upper bound so a very broad skill set cannot dominate the overall score. */
    static final double MAX_BONUS = 10.0;

    private final SystemConfigManager config;

    /** Spring injects the singleton configuration; used to resolve the evidence weight. */
    @Autowired
    public EvidenceScoreHandler(SystemConfigManager config) {
        this.config = config == null ? SystemConfigManager.getInstance() : config;
    }

    /** No-arg form (tests/embedded): resolves the singleton configuration. */
    public EvidenceScoreHandler() {
        this(SystemConfigManager.getInstance());
    }

    @Override
    public String layerName() {
        return LAYER;
    }

    @Override
    protected MatchLayerHandler.LayerResult apply(MatchContext context) {
        StudentProfile student = context.getStudent();
        Opportunity opportunity = context.getOpportunity();

        Set<String> verified = normalise(context.verifiedSkillSet());
        Set<String> claimed = normalise(student.getClaimedSkills());
        Set<String> required = normalise(opportunity.getRequiredSkills());
        Set<String> preferred = normalise(opportunity.getPreferredSkills());

        Set<String> matched = new LinkedHashSet<>();
        Set<String> missing = new LinkedHashSet<>();

        for (String skill : required) {
            if (verified.contains(skill) || claimed.contains(skill)) {
                matched.add(skill);
            } else {
                missing.add(skill);
            }
        }
        for (String skill : preferred) {
            if (verified.contains(skill) || claimed.contains(skill)) {
                matched.add(skill);
            }
        }

        context.addMatchedSkills(matched);
        context.addMissingSkills(missing);

        if (!required.isEmpty() || !preferred.isEmpty()) {
            context.addScore(ScoringWeights.COVERAGE_LAYER,
                    (1.0 - ScoringWeights.TIE_BREAK) * coverage(required, preferred, matched));
        }

        long verifiedMatches = matched.stream().filter(verified::contains).count();
        double rawBonus = Math.min(verifiedMatches * BONUS_PER_VERIFIED_SKILL, MAX_BONUS);
        double normalized = rawBonus / MAX_BONUS;
        double evidenceWeight = ScoringWeights.resolve(config).evidenceWeight;
        context.addScore(layerName(), normalized * evidenceWeight * ScoringWeights.TIE_BREAK);

        return MatchLayerHandler.LayerResult.CONTINUE;
    }

    /**
     * Share of the opportunity's skills the student meets, in {@code [0, 1]}. Required skills earn
     * {@link ScoringWeights#REQUIRED_SHARE} and preferred skills {@link ScoringWeights#PREFERRED_SHARE}; when
     * only one kind is listed it earns everything. A skill listed as both required and preferred counts as
     * required only. Returns {@code 0} when nothing is listed.
     *
     * @param required  normalised required skills
     * @param preferred normalised preferred skills
     * @param matched   normalised skills the student has
     */
    static double coverage(Set<String> required, Set<String> preferred, Set<String> matched) {
        Set<String> preferredOnly = new LinkedHashSet<>(preferred);
        preferredOnly.removeAll(required);
        boolean hasRequired = !required.isEmpty();
        boolean hasPreferred = !preferredOnly.isEmpty();
        if (hasRequired && hasPreferred) {
            return ScoringWeights.REQUIRED_SHARE * ratio(required, matched)
                    + ScoringWeights.PREFERRED_SHARE * ratio(preferredOnly, matched);
        }
        if (hasRequired) {
            return ratio(required, matched);
        }
        return hasPreferred ? ratio(preferredOnly, matched) : 0.0;
    }

    /** True when the opportunity lists at least one non-blank required or preferred skill. */
    static boolean hasSkillRequirements(Opportunity opportunity) {
        return !normalise(opportunity.getRequiredSkills()).isEmpty()
                || !normalise(opportunity.getPreferredSkills()).isEmpty();
    }

    private static double ratio(Set<String> listed, Set<String> matched) {
        long met = listed.stream().filter(matched::contains).count();
        return (double) met / listed.size();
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
