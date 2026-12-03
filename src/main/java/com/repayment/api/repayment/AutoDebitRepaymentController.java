package com.repayment.api.repayment;

import com.repayment.batch.launcher.AutoDebitRepaymentJobRunner;
import com.repayment.domain.repayment.dto.request.ResolveAutoDebitRepaymentJobFailureRequest;
import com.repayment.domain.repayment.dto.response.AutoDebitRepaymentRunResponse;
import com.repayment.domain.repayment.service.AutoDebitRepaymentJobFailureService;
import com.repayment.global.dto.ApiResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AutoDebitRepaymentController {

    private final AutoDebitRepaymentJobRunner autoDebitRepaymentJobRunner;
    private final AutoDebitRepaymentJobFailureService autoDebitRepaymentJobFailureService;

    @PostMapping("/api/batch/auto-debit-repayment")
    public ApiResponse<AutoDebitRepaymentRunResponse> run() {
        return ApiResponse.ok(autoDebitRepaymentJobRunner.runManually());
    }

    @PostMapping("/api/batch/auto-debit-repayment/executions/{jobExecutionId}/restart")
    public ApiResponse<AutoDebitRepaymentRunResponse> restart(@PathVariable Long jobExecutionId) {
        return ApiResponse.ok(autoDebitRepaymentJobRunner.restartManually(jobExecutionId));
    }

    @PostMapping("/api/batch/auto-debit-repayment/job-failures/{jobFailureId}/resolve")
    public ApiResponse<Void> resolveJobFailure(@PathVariable Long jobFailureId,
                                               @RequestBody @Valid ResolveAutoDebitRepaymentJobFailureRequest request) {
        autoDebitRepaymentJobFailureService.resolve(jobFailureId, request.getResolutionNote());
        return ApiResponse.ok(null);
    }
}
