package com.repayment.domain.repayment.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Job 실패 기록 해결 요청. 해결 메모에는 재시작하지 않고 끝낸 이유를 적는다.
 */
@Getter
@NoArgsConstructor
public class ResolveAutoDebitRepaymentJobFailureRequest {

    @NotBlank
    @Size(max = 1000)
    private String resolutionNote;
}
