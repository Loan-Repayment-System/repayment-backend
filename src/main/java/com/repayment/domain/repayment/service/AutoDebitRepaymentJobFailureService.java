package com.repayment.domain.repayment.service;

import com.repayment.domain.repayment.exception.AutoDebitRepaymentJobFailureAlreadyResolvedException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentJobFailureNotFoundException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 담당자가 재시작하지 않고 끝낸 자동 이체 상환 Job 실패 기록을 해결 표시한다.
 */
@Service
@RequiredArgsConstructor
public class AutoDebitRepaymentJobFailureService {

    private final AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;
    private final Clock clock;

    // 이미 해결한 기록은 덮어쓰지 않으므로, 바뀐 행이 없으면 이미 해결된 것이다.
    public void resolve(Long jobFailureId, String resolutionNote) {
        if (!autoDebitRepaymentJobFailureMapper.existsById(jobFailureId)) {
            throw new AutoDebitRepaymentJobFailureNotFoundException(jobFailureId);
        }
        int updated = autoDebitRepaymentJobFailureMapper.updateResolvedById(
                jobFailureId, LocalDateTime.now(clock), resolutionNote);
        if (updated == 0) {
            throw new AutoDebitRepaymentJobFailureAlreadyResolvedException(jobFailureId);
        }
    }
}
