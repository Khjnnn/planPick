package dev.planpick.agent;

import java.util.List;

/** 일정 검증 결과. errors 가 있으면 Claude 에게 되돌려 고치게 하고, warnings 는 사용자에게 보여준다. */
public record ValidationReport(List<Issue> errors, List<Issue> warnings) {

    public ValidationReport {
        errors = List.copyOf(errors);
        warnings = List.copyOf(warnings);
    }

    public boolean ok() {
        return errors.isEmpty();
    }

    public record Issue(String date, String placeId, String code, String message) {
    }
}
