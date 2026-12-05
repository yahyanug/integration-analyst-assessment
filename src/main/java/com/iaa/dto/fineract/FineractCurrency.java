package com.iaa.dto.fineract;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@JsonIgnoreProperties(ignoreUnknown = true)
@Data
@AllArgsConstructor
@NoArgsConstructor
public class FineractCurrency {
    private String code;
    private Integer decimalPlaces;
    private Integer inMultiplesOf;
}
