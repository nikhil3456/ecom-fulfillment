package io.github.nikhil3456.exceptions;

public class ProductProcessingException extends RuntimeException {
    public ProductProcessingException(String message) {
        super(message);
    }

    public ProductProcessingException(String message, Throwable cause) {
        super(message, cause);
    }
}
