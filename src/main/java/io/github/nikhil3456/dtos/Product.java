package io.github.nikhil3456.dtos;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.math.BigDecimal;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Product(String productId,
                      String productName,
                      Integer quantity,
                      BigDecimal price,
                      String customizationImageUrl) {
}
