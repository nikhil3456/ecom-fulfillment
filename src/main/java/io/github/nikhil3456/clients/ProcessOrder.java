package io.github.nikhil3456.clients;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.nikhil3456.dtos.Order;
import io.github.nikhil3456.dtos.OrderDetails;
import io.github.nikhil3456.dtos.Product;
import io.github.nikhil3456.exceptions.OrderProcessingException;
import io.github.nikhil3456.utils.Filenames;
import okhttp3.*;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;


public class ProcessOrder implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ProcessOrder.class);

    private final ProcessProduct processProduct;
    private final ExecutorService executor;
    private final Path outputDirectory;
    private final OkHttpClient client;
    private final ObjectMapper objectMapper;
    private final HttpUrl baseUrl;

    public ProcessOrder(String outputDirectory,
                        OkHttpClient client,
                        String apiUrl,
                        ObjectMapper objectMapper,
                        ExecutorService executor) { // pass a VT executor or a tuned pool

        this.outputDirectory = Path.of(Objects.requireNonNull(outputDirectory));
        this.client = Objects.requireNonNull(client);
        this.baseUrl = Objects.requireNonNull(HttpUrl.parse(apiUrl));
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.executor = Objects.requireNonNull(executor);
        this.processProduct = new ProcessProduct(this.outputDirectory, this.client);
    }

    public void processOrder(Order order) {
        try (var ignored = MDC.putCloseable("orderId", order.orderId())) {
            Files.createDirectories(this.outputDirectory);

            OrderDetails orderDetails = fetchOrderDetails(order.orderId());
            List<Product> products = orderDetails.products() == null
                    ? List.of()
                    : orderDetails.products();

            List<CompletableFuture<Void>> futures = new ArrayList<>(products.size());
            for (Product product: products) {
                futures.add(CompletableFuture.runAsync(
                        () -> processProduct.saveImageIfExists(product, order.orderId()), executor)
                );
            }

            // Wait for image tasks with an overall timeout (don’t fail the order)
            try {
                CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]))
                        .orTimeout(10, TimeUnit.SECONDS)
                        .exceptionally(ex -> null)
                        .join();
            } catch (CompletionException ignoredEx) {
                // already logged above
            }

            String slip = generateSlip(order.orderId(), orderDetails);
            postSlip(slip, order.orderId());
            updateOrderStatus(order.orderId());
            log.info("Order processed successfully");
        } catch (IOException e) {
            log.error("I/O during order processing: {}", e.getMessage(), e);
            throw new OrderProcessingException("I/O error while processing order " + order.orderId(), e);
        } catch (RuntimeException e) {
            throw new OrderProcessingException("Order processing failed for " + order.orderId(), e);
        }
    }

    private OrderDetails fetchOrderDetails(String orderId) throws IOException {
        HttpUrl url = baseUrl.newBuilder()
                .addPathSegment(orderId)
                .build();

        Request request = new Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .get()
                .build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String b = safePeekBody(response);
                throw new OrderProcessingException(
                        "Non-2xx response fetching order %s: HTTP %d %s"
                                .formatted(orderId, response.code(), b)
                );
            }
            ResponseBody rb = response.body();
            if (rb == null) throw new OrderProcessingException("Empty body for order " + orderId);
            return objectMapper.readValue(rb.charStream(), OrderDetails.class);
        }
    }

    private String generateSlip(String orderId, OrderDetails orderDetails) throws IOException {
        String filename = String.format("order_%s_slip.txt", Filenames.sanitize(orderId));
        String content = buildSlip(orderId, orderDetails);
        Path target = Filenames.safeResolve(outputDirectory, filename);
        Files.writeString(target, content, CREATE, TRUNCATE_EXISTING);
        return content;
    }

    @NotNull
    private static String buildSlip(String orderId, OrderDetails orderDetails) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format("Order ID: %s%n", orderId));
        sb.append(String.format("Customer ID: %s%n", orderDetails.customerId()));
        sb.append("Items:\n");
        BigDecimal totalPrice = BigDecimal.ZERO;
        for (Product product: orderDetails.products()) {
            sb.append(String.format("- %s", product.productName()));
            if (product.customizationImageUrl() != null && !product.customizationImageUrl().isEmpty()) {
                sb.append("[Custom Image Processed]");
            }
            sb.append("\n");
            totalPrice = totalPrice.add(product.price().multiply(BigDecimal.valueOf(product.quantity())));
        }

        sb.append(String.format("TOTAL: $%s%n", totalPrice));
        return sb.toString();
    }

    private void updateOrderStatus(String orderId) {
        HttpUrl url = baseUrl.newBuilder()
                .addPathSegment("orders")
                .addPathSegment(orderId)
                .addPathSegment("status")
                .build();

        RequestBody body = RequestBody.create(
                "{\"status\":\"PROCESSED\"}",
                MediaType.parse("application/json")
        );

        Request request = new Request.Builder().url(url).put(body).build();

        try (Response response = client.newCall(request).execute()) {
            if (!response.isSuccessful()) {
                String err = safePeekBody(response);
                throw new OrderProcessingException(
                        "Failed updating status for %s: HTTP %d %s"
                                .formatted(orderId, response.code(), err));
            }
        } catch (IOException e) {
            throw new OrderProcessingException("I/O updating status for " + orderId, e);
        }
    }

    private void postSlip(String slip, String orderId) {
        HttpUrl url = baseUrl.newBuilder()
                .addPathSegment("orders")
                .addPathSegment(orderId)
                .addPathSegment("slip")
                .build();

        record SlipPayload(String orderId, String content) {}
        String json;
        try {
            json = objectMapper.writeValueAsString(new SlipPayload(orderId, slip));
        } catch (Exception e) {
            throw new OrderProcessingException("Failed to serialize slip for " + orderId, e);
        }

        RequestBody body = RequestBody.create(json, MediaType.parse("application/json"));
        Request request = new Request.Builder()
                .url(url)
                .post(body)
                .build();

        try (Response response = client.newCall(request).execute())  {
            if (!response.isSuccessful()) {
                String b = safePeekBody(response);
                throw new OrderProcessingException(
                        "Failed posting slip for %s: HTTP %d %s"
                                .formatted(orderId, response.code(), b)
                );
            }
        } catch (IOException e) {
            throw new OrderProcessingException("I/O posting slip for " + orderId, e);
        }
    }

    private static String safePeekBody(Response resp) {
        try {
            return resp.peekBody(2048).string().replaceAll("\\s+", " ").trim();
        } catch (IOException e) {
            return "<unavailable>";
        }
    }

    @Override
    public void close() {
        // Cleanly shutdown the provided executor if it’s not managed elsewhere
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }

    // Convenience factory for virtual threads if you want:
    public static ExecutorService newVtExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }
}
