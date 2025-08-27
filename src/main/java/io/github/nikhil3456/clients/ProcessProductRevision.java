package io.github.nikhil3456.clients;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.nikhil3456.dtos.Product;
import io.github.nikhil3456.exceptions.ProductProcessingException;
import io.github.nikhil3456.utils.Filenames;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;

public class ProcessProductRevision {
    private static final Logger log = LoggerFactory.getLogger(ProcessProductRevision.class);

    private final OkHttpClient client;
    private final ObjectMapper objectMapper;
    private final Path outputDirectory;

    public ProcessProductRevision(OkHttpClient client, ObjectMapper objectMapper, Path outputDirectory) {
        this.client = Objects.requireNonNull(client);
        this.objectMapper = Objects.requireNonNull(objectMapper);
        this.outputDirectory = Objects.requireNonNull(outputDirectory);
    }

    public void saveImageIfExists(Product product, String orderId) {
        String imageUrl = product.customizationImageUrl();
        if (imageUrl == null || imageUrl.isBlank()) {
            log.debug("No customization image for product {}", product.productId());
            return;
        }

        try {
            Files.createDirectories(outputDirectory.resolve("images"));

            Request request = new Request.Builder()
                    .url(imageUrl)
                    .get()
                    .build();

            try (Response response = client.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    String b = safePeekBody(response);
                    throw new ProductProcessingException(
                            "Non-2xx when downloading image for product %s: HTTP %d %s"
                                    .formatted(product.productId(), response.code(), b)
                    );
                }

                ResponseBody responseBody = response.body();
                if (responseBody == null) {
                    throw new ProductProcessingException("Empty response body when downloading image for product " + product.productId());
                }

                String filename = String.format("order_%s_product_%s.jpg", Filenames.sanitize(orderId), Filenames.sanitize(product.productId()));
                Path tempFile = Files.createTempFile(this.outputDirectory, "dl-", ".part");
                Path target = this.outputDirectory.resolve(filename).normalize();

                try (InputStream in = responseBody.byteStream()) {
                    Files.copy(in, tempFile);
                }
                Files.move(tempFile, target, ATOMIC_MOVE, REPLACE_EXISTING);
                log.info("Saved product image: {}", target.getFileName());
            }
        } catch (IOException e) {
            log.error("Encountered I/O exception in downloading image for product {}, in order {}: {}", product.productId(), orderId, e.getMessage(), e);
            throw new ProductProcessingException("I/O error while downloading image for product " + product.productId(), e);
        }
    }

    private static String safePeekBody(Response response) {
        try {
            ResponseBody body = response.peekBody(2048);
            return body.string().replaceAll("\\s+", " ").trim();
        } catch (IOException e) {
            return "<unavailable>";
        }
    }
}
