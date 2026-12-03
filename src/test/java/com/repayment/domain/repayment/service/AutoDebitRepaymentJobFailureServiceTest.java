package com.repayment.domain.repayment.service;

import com.repayment.domain.repayment.exception.AutoDebitRepaymentJobFailureAlreadyResolvedException;
import com.repayment.domain.repayment.exception.AutoDebitRepaymentJobFailureNotFoundException;
import com.repayment.domain.repayment.mapper.AutoDebitRepaymentJobFailureMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

@ExtendWith(MockitoExtension.class)
@DisplayName("자동 이체 상환 Job 실패 기록 해결")
class AutoDebitRepaymentJobFailureServiceTest {

    // 서울 2026-10-17 14:00 = UTC 2026-10-17 05:00
    private static final Clock TWO_PM_IN_SEOUL = Clock.fixed(Instant.parse("2026-10-17T05:00:00Z"), ZoneId.of("Asia/Seoul"));
    private static final String NOTE = "13:00 정시 실행이 남은 대출을 처리함";

    @Mock
    private AutoDebitRepaymentJobFailureMapper autoDebitRepaymentJobFailureMapper;

    private AutoDebitRepaymentJobFailureService service;

    @BeforeEach
    void setUp() {
        service = new AutoDebitRepaymentJobFailureService(autoDebitRepaymentJobFailureMapper, TWO_PM_IN_SEOUL);
    }

    @Nested
    @DisplayName("Job 실패 기록 3이 있을 때")
    class Job_실패_기록이_있음 {

        @BeforeEach
        void setUp() {
            given(autoDebitRepaymentJobFailureMapper.existsById(3L)).willReturn(true);
        }

        @Test
        @DisplayName("미해결이면 3을 해결 일시 10/17 14:00과 해결 메모로 해결 표시한다")
        void 지금_시각과_메모로_해결_표시한다() {
            // given
            given(autoDebitRepaymentJobFailureMapper.updateResolvedById(3L, LocalDateTime.of(2026, 10, 17, 14, 0), NOTE))
                    .willReturn(1);

            // when
            service.resolve(3L, NOTE);

            // then
            then(autoDebitRepaymentJobFailureMapper).should()
                    .updateResolvedById(3L, LocalDateTime.of(2026, 10, 17, 14, 0), NOTE);
        }

        @Test
        @DisplayName("이미 해결돼 바뀐 행이 0이면 이미 해결됐다는 예외를 던진다")
        void 이미_해결됐으면_예외를_던진다() {
            // given
            given(autoDebitRepaymentJobFailureMapper.updateResolvedById(anyLong(), any(), anyString())).willReturn(0);

            // when
            Throwable thrown = catchThrowable(() -> service.resolve(3L, NOTE));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentJobFailureAlreadyResolvedException.class);
        }
    }

    @Nested
    @DisplayName("Job 실패 기록 99가 없을 때")
    class Job_실패_기록이_없음 {

        @Test
        @DisplayName("99를 해결하면 찾지 못했다는 예외를 던지고 해결 표시하지 않는다")
        void 없으면_예외를_던지고_해결_표시하지_않는다() {
            // given
            given(autoDebitRepaymentJobFailureMapper.existsById(99L)).willReturn(false);

            // when
            Throwable thrown = catchThrowable(() -> service.resolve(99L, NOTE));

            // then
            assertThat(thrown).isInstanceOf(AutoDebitRepaymentJobFailureNotFoundException.class);
            then(autoDebitRepaymentJobFailureMapper).should(never()).updateResolvedById(anyLong(), any(), anyString());
        }
    }
}
