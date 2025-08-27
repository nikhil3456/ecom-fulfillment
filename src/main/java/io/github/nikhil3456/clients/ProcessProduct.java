package io.github.nikhil3456.clients;

import io.github.nikhil3456.dtos.Product;
import io.github.nikhil3456.exceptions.ProductProcessingException;
import io.github.nikhil3456.utils.Filenames;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;


public class ProcessProduct {
    private static final Logger log = LoggerFactory.getLogger(ProcessProduct.class);

    private final Path outputDirectoryPath;
    private final OkHttpClient client;

    public ProcessProduct(Path outputDirectoryPath, OkHttpClient client) {
        this.outputDirectoryPath = Objects.requireNonNull(outputDirectoryPath);
        this.client = Objects.requireNonNull(client);
    }

    public void saveImageIfExists(Product product, String orderId) {
        String imageUrl = product.customizationImageUrl();
        if (imageUrl == null || imageUrl.isBlank()) {
            log.debug("No customization image for product {}", product.productId());
        }

        try {
            Request request = new Request.Builder().url(Objects.requireNonNull(imageUrl)).get().build();

            try (Response response = client.newCall(request).execute()) {
                if (!response.isSuccessful()) {
                    String body = safePeekBody(response);
                    throw new ProductProcessingException(
                            "Non-2xx when downloading image for product %s: HTTP %d %s"
                                    .formatted(product.productId(), response.code(), body)
                    );
                }

                ResponseBody responseBody = response.body();

                if (responseBody == null) {
                    throw new ProductProcessingException("Empty body while downloading image of product: " + product.productId());
                }

                String ext = guessExtension(response.header("Content-Type"));
                String targetName = "order_%s_prod_%s%s"
                        .formatted(Filenames.sanitize(orderId), Filenames.sanitize(product.productId()), ext);
                Path target = Filenames.safeResolve(outputDirectoryPath, targetName);
                Path temp = Files.createTempFile(this.outputDirectoryPath, "dl-", ".part");

                try (InputStream inputStream = responseBody.byteStream()) {
                    // consider guarding very large files if needed
                    Files.copy(inputStream, temp, REPLACE_EXISTING);
                }
                Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.error("Error while downloading image of product {}: {}", product.productId(), e.getMessage(), e);
            throw new ProductProcessingException("I/O error while downloading image of product: " + product.productId(), e);
        }
    }

    private static String safePeekBody(Response resp) {
        try {
            ResponseBody b = resp.peekBody(2048); // small peek to avoid memory blowups
            return b.string().replaceAll("\\s+", " ").trim();
        } catch (IOException e) {
            return "<unavailable>";
        }
    }

    private static String guessExtension(String contentType) {
        if (contentType == null) return ".bin";
        if (contentType.contains("jpeg")) return ".jpg";
        if (contentType.contains("png"))  return ".png";
        if (contentType.contains("gif"))  return ".gif";
        return ".bin";
    }
}
