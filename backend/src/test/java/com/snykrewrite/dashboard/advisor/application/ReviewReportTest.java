package com.snykrewrite.dashboard.advisor.application;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;

class ReviewReportTest {

    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void splitsReportFromTheTrailingDecisionBlock() {
        String text = """
                ## Verdict
                Sound plan.
                ```xml
                <parent/>
                ```
                ```json
                {"summary": "ok", "steps": [{"step": 1, "decision": "ACCEPT", "reason": "fine"}]}
                ```
                """;
        ReviewReport r = ReviewReport.parse(text, json);
        assertThat(r.markdown()).startsWith("## Verdict").contains("```xml").doesNotContain("\"summary\"");
        assertThat(r.decisions()).contains("\"decision\": \"ACCEPT\"");
    }

    @Test
    void keepsEverythingAsReportWhenTheBlockIsMissingOrInvalid() {
        assertThat(ReviewReport.parse("## Verdict\nNo json here", json).decisions()).isNull();
        ReviewReport broken = ReviewReport.parse("## Verdict\n```json\n{not json\n```", json);
        assertThat(broken.decisions()).isNull();
        assertThat(broken.markdown()).contains("{not json");
    }
}
