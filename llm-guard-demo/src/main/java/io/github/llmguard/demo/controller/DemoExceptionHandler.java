package io.github.llmguard.demo.controller;

import io.github.llmguard.core.exception.BudgetExceededException;
import io.github.llmguard.core.exception.LlmGuardException;
import io.github.llmguard.core.exception.ProviderClientException;
import io.github.llmguard.core.exception.QuotaExceededException;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class DemoExceptionHandler {

    @ExceptionHandler(QuotaExceededException.class)
    public ResponseEntity<Map<String, Object>> handleQuotaExceeded(QuotaExceededException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                "errorCode", ex.getErrorCode(),
                "message", ex.getMessage(),
                "quotaKey", ex.getQuotaKey(),
                "usedTokens", ex.getUsedTokens(),
                "maxTokens", ex.getMaxTokens(),
                "resetAfterSeconds", ex.getResetAfterSeconds()
        ));
    }

    @ExceptionHandler(BudgetExceededException.class)
    public ResponseEntity<Map<String, Object>> handleBudgetExceeded(BudgetExceededException ex) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                "errorCode", ex.getErrorCode(),
                "message", ex.getMessage(),
                "budgetKey", ex.getBudgetKey(),
                "usedAmount", ex.getUsedAmount(),
                "maxAmount", ex.getMaxAmount(),
                "currency", ex.getCurrency(),
                "resetAfterSeconds", ex.getResetAfterSeconds()
        ));
    }

    @ExceptionHandler(ProviderClientException.class)
    public ResponseEntity<Map<String, Object>> handleProviderClient(ProviderClientException ex) {
        return ResponseEntity.status(ex.getHttpStatus()).body(Map.of(
                "errorCode", ex.getErrorCode(),
                "provider", ex.getProviderName(),
                "message", ex.getMessage()
        ));
    }

    @ExceptionHandler(LlmGuardException.class)
    public ResponseEntity<Map<String, Object>> handleLlmGuard(LlmGuardException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of(
                "errorCode", ex.getErrorCode(),
                "message", ex.getMessage()
        ));
    }
}
