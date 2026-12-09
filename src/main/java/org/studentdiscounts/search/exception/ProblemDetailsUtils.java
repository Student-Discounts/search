package org.studentdiscounts.search.exception;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;


@NoArgsConstructor(access = AccessLevel.PRIVATE)
public class ProblemDetailsUtils {

    public static ProblemDetail problemDetail(HttpStatusCode status, String title, String detail) {
        var problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
