package io.github.nikhil3456.clients;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.nikhil3456.dtos.Order;
import io.github.nikhil3456.dtos.OrderDetails;
import io.github.nikhil3456.dtos.Product;
import io.github.nikhil3456.exceptions.OrderProcessingException;
import okhttp3.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.*;

public class ProcessOrderRevision implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(ProcessOrderRevision.class);

    private final OkHttpClient client;
    private final ObjectMapper objectMapper;
    private final HttpUrl baseUrl;
    private final ExecutorService executor;
    private final Path outputDirectory ;
    private final ProcessProduct processProduct;

    public ProcessOrderRevision(String apiUrl, String outputDirectory, OkHttpClient client, ObjectMapper objectMapper, ExecutorService executor) {
        this.client = Objects.requireNonNull(client);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.baseUrl = Objects.requireNonNull(HttpUrl.get(apiUrl));
        this.outputDirectory = Objects.requireNonNull(Path.of(outputDirectory));
        this.executor = Objects.requireNonNull(executor);
        this.processProduct = new ProcessProduct(this.outputDirectory, this.client);
    }

    private OrderDetails fetchOrderDetails(String orderId) throws IOException {
        Request request = new Request.Builder()
                .url(baseUrl.newBuilder().addPathSegment(orderId).build())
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

            ResponseBody body = response.body();
            if (body == null) throw new OrderProcessingException("Empty body for order " + orderId);
            return objectMapper.readValue(body.charStream(), OrderDetails.class);
        }
    }

    public void processOrder(Order order) {
        try (var ignored = MDC.putCloseable("orderId", order.orderId())) {
            Files.createDirectories(this.outputDirectory);
            OrderDetails orderDetails = fetchOrderDetails(order.orderId());

            // get products
            List<Product> products = orderDetails.products();
            if (products == null) products = new ArrayList<>();

            // process products
            List<CompletableFuture<Void>> futures = new ArrayList<>();
            for (Product product: products) {
                futures.add(CompletableFuture.runAsync(() -> {
                    this.processProduct.saveImageIfExists(product, order.orderId());
                }));
            }

            try {
                CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();
            } catch (CompletionException ce) {
                // ignore: business requirement
            }

            String slip = this.generateSlip(order.orderId(), orderDetails);
            this.postSlip(slip);
            updateOrderStatus(order.orderId());
            log.info("Order processed successfully");

        } catch (IOException e) {
            log.error("Encountered I/O exception while processing order {}: {}", order.orderId(), e.getMessage(), e);
            throw new OrderProcessingException("Encountered I/O exception while processing order " + order.orderId(), e);
        } catch (RuntimeException e) {
            throw new OrderProcessingException("Order processing failed for " + order.orderId(), e);
        }
    }

    public static ExecutorService getVTExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    private static String safePeekBody(Response response) {
        try {
            ResponseBody body = response.peekBody(2048);
            return body.string().replaceAll("\\s+", " ").trim();
        } catch (IOException e) {
            return "<unavailable>";
        }
    }

    @Override
    public void close() throws Exception {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            executor.shutdownNow();
        }
    }
}
