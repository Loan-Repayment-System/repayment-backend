package com.repayment.domain.failure.mapper;

import com.repayment.domain.failure.dto.response.ProcessingFailureResponse;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface ProcessingFailureMapper {

    int insertProcessingFailure(ProcessingFailureResponse processingFailure);
}
