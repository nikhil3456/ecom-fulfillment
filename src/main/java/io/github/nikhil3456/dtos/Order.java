package io.github.nikhil3456.dtos;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record Order(@JsonProperty("id") String orderId,
                    String userId,
                    @JsonProperty("title") String customerSummary) {
}
