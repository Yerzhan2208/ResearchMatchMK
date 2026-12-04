package com.researchmatch.matching;

import com.researchmatch.config.InvalidRequestException;
import com.researchmatch.config.ResourceNotFoundException;
import com.researchmatch.factory.MatchResultBuilder;
import com.researchmatch.models.MatchResult;
import com.researchmatch.models.Opportunity;
import com.researchmatch.models.StudentProfile;
import com.researchmatch.repository.OpportunityRepository;
import com.researchmatch.repository.StudentRepository;
import com.researchmatch.repository.SystemConfigManager;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Public entry point for student–opportunity matching (Member 2).
 *
 * <p>Consumers: {@code ResearchMatchFacade} (Member 4) and tests (Member 5). {@link #evaluate(Long, Long)}
 * runs the Eligibility → Semantic → Evidence → Explanation chain and assembles a {@link MatchResult} with
 * {@link MatchResultBuilder}. {@link #rankOpportunities(Long, String)} evaluates candidate opportunities,
 * excludes ineligible pairs, and ranks the rest with the requested strategy.
 */
@Service
public class MatchingEngine {

    private final StudentRepository studentRepository;
    private final OpportunityRepository opportunityRepository;
    private final SystemConfigManager config;
    private final Map<String, RankingStrategy> strategies;
    private final MatchLayerHandler head;

    /**
     * @param strategies every {@link RankingStrategy} bean, keyed by {@link RankingStrategy#name()}
     */
    public MatchingEngine(StudentRepository studentRepository,
                          OpportunityRepository opportunityRepository,
                          SystemConfigManager config,
                          List<RankingStrategy> strategies) {
        this.studentRepository = Objects.requireNonNull(studentRepository, "studentRepository");
        this.opportunityRepository = Objects.requireNonNull(opportunityRepository, "opportunityRepository");
        this.config = Objects.requireNonNull(config, "config");
        this.strategies = Objects.requireNonNull(strategies, "strategies").stream()
                .collect(Collectors.toUnmodifiableMap(RankingStrategy::name, Function.identity()));
        this.head = buildChain(config);
    }

    /**
     * Assembles Eligibility → Semantic → Evidence → Explanation. The {@code SemanticMatchHandler} and
     * {@code EvidenceScoreHandler} share the engine's {@link SystemConfigManager} so weight resolution is
     * consistent across both scoring layers.
     */
    private static MatchLayerHandler buildChain(SystemConfigManager config) {
        MatchLayerHandler explanation = new ExplanationHandler();
        MatchLayerHandler evidence = new EvidenceScoreHandler(config);
        MatchLayerHandler semantic = new SemanticMatchHandler(config);
        MatchLayerHandler eligibility = new EligibilityFilterHandler();
        return link(eligibility, link(semantic, link(evidence, explanation)));
    }

    /** Links {@code handler} before {@code next} by overriding {@code handle} to defer to it. */
    private static MatchLayerHandler link(MatchLayerHandler handler, MatchLayerHandler next) {
        return new MatchLayerHandler() {
            @Override
            public String layerName() {
                return handler.layerName();
            }

            @Override
            public LayerResult evaluate(MatchContext context) {
                return handler.evaluate(context);
            }

            @Override
            public MatchContext handle(MatchContext context, MatchLayerHandler ignored) {
                return MatchLayerHandler.super.handle(context, next);
            }
        };
    }

    /**
     * Evaluates one pair through the handler chain and builds the result.
     *
     * @return never null; {@code eligible == false} carries the reason in the explanation
     * @throws ResourceNotFoundException if either id does not exist
     * @throws InvalidRequestException   if an id is null
     */
    public MatchResult evaluate(Long studentId, Long opportunityId) {
        if (studentId == null || opportunityId == null) {
            throw new InvalidRequestException("Both a student id and an opportunity id are required");
        }
        StudentProfile student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student " + studentId + " not found"));
        Opportunity opportunity = opportunityRepository.findById(opportunityId)
                .orElseThrow(() -> new ResourceNotFoundException("Opportunity " + opportunityId + " not found"));
        return evaluatePair(student, opportunity);
    }

    /** Runs the chain for an already-loaded pair and builds its {@link MatchResult}. Never null. */
    private MatchResult evaluatePair(StudentProfile student, Opportunity opportunity) {
        MatchContext context = newContext(student, opportunity);
        MatchContext done = head.handle(context, null);

        return new MatchResultBuilder()
                .studentId(student.getId())
                .opportunityId(opportunity.getId())
                .totalScore(done.getTotalScore())
                .eligible(done.isEligible())
                .matchedSkills(done.getMatchedSkills())
                .missingSkills(done.getMissingSkills())
                .explanationSummary(done.getExplanationSummary())
                .recommendedPrep(done.getRecommendedPrep())
                .build();
    }

    /**
     * Evaluates {@code studentId} against every (or every beginner-friendly) opportunity and ranks them.
     *
     * @param strategyName a {@link RankingStrategy#name()}; null/blank defaults to balanced, unknown names
     *                     raise {@code InvalidRequestException}
     * @return never null, ordered by the strategy, capped at {@code matching.maxResults}
     * @throws ResourceNotFoundException if the student does not exist
     * @throws InvalidRequestException   if {@code studentId} is null
     */
    public List<MatchResult> rankOpportunities(Long studentId, String strategyName) {
        if (studentId == null) {
            throw new InvalidRequestException("A student id is required to rank opportunities");
        }
        StudentProfile student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student " + studentId + " not found"));

        RankingStrategy ranking = strategy(strategyName);

        List<Opportunity> candidates = BalancedMatchStrategy.NAME.equals(ranking.name())
                || SkillStrictStrategy.NAME.equals(ranking.name())
                ? opportunityRepository.findAll()
                : opportunityRepository.findByBeginnerFriendlyTrue();
        if (candidates == null) {
            candidates = List.of();
        }

        List<MatchResult> results = candidates.stream()
                .filter(Objects::nonNull)
                .map(opportunity -> evaluatePair(student, opportunity))
                .filter(MatchResult::isEligible)
                .collect(Collectors.toCollection(java.util.ArrayList::new));

        List<MatchResult> ranked = ranking.rank(results);
        int limit = config.getInt(SystemConfigManager.KEY_MAX_MATCH_RESULTS, 20);
        if (limit < 0) {
            limit = 0;
        }
        return ranked.size() > limit ? new java.util.ArrayList<>(ranked.subList(0, limit)) : ranked;
    }

    /**
     * Evaluates and ranks every opportunity the strategy considers, <em>including</em> the pairs the student
     * is not eligible for. Ineligible results carry {@code eligible == false} and the reason in their
     * explanation, so a caller can show "you cannot apply, and here is why" instead of hiding the row.
     *
     * <p>{@link #rankOpportunities(Long, String)} remains the right call when only applicable opportunities
     * matter. This variant exists so the discovery feed can account for every published opportunity: a
     * professor who publishes a job and sees nothing appear on the student's side has no way to tell a
     * filtering rule apart from a broken save.
     *
     * <p>Eligible results come first, in strategy order; ineligible results follow, also ranked, so the
     * student still sees the closest misses first.
     *
     * @param strategyName a {@link RankingStrategy#name()}; null/blank defaults to balanced
     * @return never null; not capped, because hiding ineligible rows would defeat the purpose
     * @throws ResourceNotFoundException if the student does not exist
     * @throws InvalidRequestException   if {@code studentId} is null or the strategy is unknown
     */
    public List<MatchResult> rankOpportunitiesIncludingIneligible(Long studentId, String strategyName) {
        if (studentId == null) {
            throw new InvalidRequestException("A student id is required to rank opportunities");
        }
        StudentProfile student = studentRepository.findById(studentId)
                .orElseThrow(() -> new ResourceNotFoundException("Student " + studentId + " not found"));

        RankingStrategy ranking = strategy(strategyName);

        List<Opportunity> candidates = BalancedMatchStrategy.NAME.equals(ranking.name())
                || SkillStrictStrategy.NAME.equals(ranking.name())
                ? opportunityRepository.findAll()
                : opportunityRepository.findByBeginnerFriendlyTrue();
        if (candidates == null) {
            candidates = List.of();
        }

        java.util.List<MatchResult> results = candidates.stream()
                .filter(Objects::nonNull)
                .map(opportunity -> evaluatePair(student, opportunity))
                .collect(Collectors.toCollection(java.util.ArrayList::new));

        java.util.List<MatchResult> eligible = results.stream()
                .filter(MatchResult::isEligible)
                .collect(Collectors.toCollection(java.util.ArrayList::new));
        java.util.List<MatchResult> ineligible = results.stream()
                .filter(result -> !result.isEligible())
                .collect(Collectors.toCollection(java.util.ArrayList::new));

        List<MatchResult> ranked = new java.util.ArrayList<>(ranking.rank(eligible));
        ranked.addAll(ranking.rank(ineligible));
        return ranked;
    }

    /** Resolves a configured strategy name; the default name is {@link BalancedMatchStrategy#NAME}. */
    public RankingStrategy strategy(String strategyName) {
        String wanted = (strategyName == null || strategyName.isBlank())
                ? BalancedMatchStrategy.NAME : strategyName.trim();
        RankingStrategy strategy = strategies.get(wanted);
        if (strategy == null) {
            throw new InvalidRequestException("Unknown ranking strategy: " + wanted);
        }
        return strategy;
    }

    public StudentRepository getStudentRepository() {
        return studentRepository;
    }

    public OpportunityRepository getOpportunityRepository() {
        return opportunityRepository;
    }

    public SystemConfigManager getConfig() {
        return config;
    }

    /** Convenience for subclasses/tests; no business logic. */
    protected MatchContext newContext(StudentProfile student, Opportunity opportunity) {
        return new MatchContext(student, opportunity);
    }
}
