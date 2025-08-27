package io.github.nikhil3456.dtos;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record OrderDetails(String customerId, String invoicePdfUrl, List<Product> products) {
}
