package com.repayment.domain.repayment.mapper;

import com.repayment.domain.repayment.dto.response.CollectionRequestResponse;
import com.repayment.global.code.CollectionRequestStatus;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface CollectionRequestMapper {

    int insertCollectionRequest(CollectionRequestResponse collectionRequest);

    /**
     * 대출에 요청·집금 완료 상태인 집금 요청이 있는지 본다. 상환 완료·거절은 끝난 건이라 보지 않는다.
     */
    boolean existsInProgressByLoanAccountId(Long loanAccountId);

    /**
     * 요청·집금 완료 상태이고 다음 시도 시각이 now 이전이며 시도 횟수가 상한 미만인 집금 요청을, 다음 시도 시각이 이른 것부터 가져온다.
     */
    List<CollectionRequestResponse> findRetryTargets(LocalDateTime now);

    /**
     * 상태가 status인 집금 요청 건수를 센다.
     */
    long countByStatus(CollectionRequestStatus status);

    /**
     * 시도 횟수를 1 올리고 다음 시도 시각을 바꾼다.
     */
    int updateRetryAttempt(@Param("collectionRequestId") Long collectionRequestId,
                           @Param("nextRetryAt") LocalDateTime nextRetryAt);

    /**
     * 시도 횟수를 상한으로 올려, 재처리 대상 조회가 더 가져오지 않게 한다.
     */
    int updateRetryCountToLimit(Long collectionRequestId);

    /**
     * 상태가 from일 때만 to로 바꾼다. 이미 바뀐 행은 건드리지 않고 0을 돌려준다.
     */
    int updateCollectionRequestStatus(@Param("collectionRequestId") Long collectionRequestId,
                                      @Param("from") CollectionRequestStatus from,
                                      @Param("to") CollectionRequestStatus to);
}
