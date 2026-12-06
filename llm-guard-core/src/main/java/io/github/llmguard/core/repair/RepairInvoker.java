package io.github.llmguard.core.repair;

import io.github.llmguard.core.model.LlmRequest;
import io.github.llmguard.core.model.LlmResponse;

/**
 * Callback invoked by {@link JsonRepairEngine} to resend a repair prompt using client failover routing.
 */
@FunctionalInterface
public interface RepairInvoker {

    LlmResponse invoke(LlmRequest repairRequest);
}
