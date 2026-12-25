package com.lawdesk.reports;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.lawdesk.cases.CaseReportQueries.StatusGroup;
import com.lawdesk.cases.CaseStatus;
import com.lawdesk.cases.CaseType;
import com.lawdesk.proceedings.Outcome;
import com.lawdesk.proceedings.Stage;

/**
 * LD-078: an export names every value a case can hold, in both languages. A value added to an enumeration without a label
 * once made the case inventory answer 500 for every case of that type (LD-075 added the urgent type).
 */
class ReportLabelsCoverageTest {

    @Test
    void everyStatusTypeStageGroupAndOutcomeHasAWordInArabicAndEnglish() {
        for (String lang : new String[] {"ar", "en"}) {
            ReportLabels labels = ReportLabels.of(lang);
            for (CaseStatus status : CaseStatus.values()) {
                assertThat(labels.status(status)).as(lang + " " + status).isNotBlank();
            }
            for (CaseType type : CaseType.values()) {
                assertThat(labels.type(type)).as(lang + " " + type).isNotBlank();
            }
            for (Stage stage : Stage.values()) {
                assertThat(labels.stage(stage)).as(lang + " " + stage).isNotBlank();
            }
            for (StatusGroup group : StatusGroup.values()) {
                assertThat(labels.group(group)).as(lang + " " + group).isNotBlank();
            }
            for (Outcome outcome : Outcome.values()) {
                assertThat(labels.outcome(outcome)).as(lang + " " + outcome).isNotBlank();
            }
        }
    }
}
