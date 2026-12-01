package com.lawdesk.pleadings;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.lawdesk.api.BusinessRuleException;

/**
 * LD-070: a new judgment is stored together with the court's result on every request it could decide, or not at all. The
 * requests are those of the case that were not submitted after the judgment's date and not raised in a stage outside the
 * judged proceeding and the ones it came from. Judgments recorded before keep what they have.
 */
@Component
public class JudgmentClaims {

    public static final String MISSING = "JUDGMENT_CLAIM_RESULTS_MISSING";

    private final JdbcClient jdbc;
    private final ResultService results;

    JudgmentClaims(JdbcClient jdbc, ResultService results) {
        this.jdbc = jdbc;
        this.results = results;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void recordWithNewJudgment(UUID judgmentId, UUID caseId, UUID proceedingId, LocalDate judgmentDate,
            List<ResultRequests.ClaimEntry> entries) {
        List<UUID> given = entries.stream().map(ResultRequests.ClaimEntry::claimId).toList();
        List<Required> missing = jdbc.sql("""
                        with recursive chain as (
                            select id, parent_proceeding_id from proceeding where id = :proceeding
                            union
                            select p.id, p.parent_proceeding_id from proceeding p join chain c on p.id = c.parent_proceeding_id)
                        select id, seq from claim
                        where case_id = :case and (stage_id is null or stage_id in (select id from chain))
                          and (submitted_on is null or submitted_on <= :date)
                        order by seq""")
                .param("proceeding", proceedingId).param("case", caseId).param("date", judgmentDate)
                .query((rs, n) -> new Required(rs.getObject("id", UUID.class), rs.getInt("seq"))).list()
                .stream().filter(claim -> !given.contains(claim.id())).toList();
        if (!missing.isEmpty()) {
            throw new BusinessRuleException(MISSING, "no result is given for request(s) "
                    + missing.stream().map(claim -> String.valueOf(claim.seq())).collect(Collectors.joining(", ")));
        }
        if (!entries.isEmpty()) {
            results.recordClaimResults(judgmentId, new ResultRequests.ClaimResults(entries));
        }
    }

    private record Required(UUID id, int seq) {
    }
}
