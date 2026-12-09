package com.aibuddy.lms.course;

import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(basePackages = {"com.aibuddy.lms.media", "com.aibuddy.lms.live",
        "com.aibuddy.lms.attendance", "com.aibuddy.lms.assessment"})
class CourseFeatureErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ProblemDetail featureError(ResponseStatusException error) {
        if (error.getReason() == null) return ProblemDetail.forStatus(error.getStatusCode());
        return ProblemDetail.forStatusAndDetail(error.getStatusCode(),error.getReason());
    }
}
