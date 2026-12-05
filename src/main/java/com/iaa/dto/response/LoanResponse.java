package com.iaa.dto.response;

import com.iaa.dto.LoanScheduleData;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@AllArgsConstructor
@NoArgsConstructor
public class LoanResponse {
    private String code;
    private String message;
    private LoanScheduleData data;
}
