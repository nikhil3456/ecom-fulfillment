package io.github.nikhil3456.clients;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.nikhil3456.dtos.Order;
import io.github.nikhil3456.dtos.OrderDetails;
import io.github.nikhil3456.dtos.Product;
import io.github.nikhil3456.exceptions.OrderProcessingException;
import okhttp3.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProcessOrderTest {

    @Mock
    OkHttpClient client;

    @Mock
    Call call;

    @TempDir
    Path tempDir;

    ObjectMapper mapper = new ObjectMapper();
    ExecutorService executor = Executors.newSingleThreadExecutor();

    ProcessOrder processOrder;

    @BeforeEach
    void setup() {
        processOrder = new ProcessOrder(
                tempDir.toString(),
                client,
                "http://localhost/api",
                mapper,
                executor
        );
    }

    @AfterEach
    void cleanup() {
        processOrder.close();
        executor.shutdown();
    }

    @Test
    void shouldProcessOrderSuccessfully() throws Exception {
        // Arrange
        Order order = new Order("order123", "user123", "User: user123");
        OrderDetails details = new OrderDetails("cust1", "http://pdf.com/pdfs", List.of(
                new Product("p1", "T-Shirt", 2, BigDecimal.valueOf(10), "http://image.com/img.png")
        ));
        String orderDetailsJson = mapper.writeValueAsString(details);

        mockHttpResponse(orderDetailsJson, 200); // first call
        mockHttpResponse("", 200); // postSlip
        mockHttpResponse("", 200); // updateOrderStatus

        processOrder.processOrder(order);

        Path slipFile = tempDir.resolve("order_order123_slip.txt");
        assertThat(slipFile).exists();

        String content = Files.readString(slipFile);
        assertThat(content).contains("Order ID: order123", "Customer ID: cust1", "TOTAL: $20");
        verify(client, times(3)).newCall(any(Request.class));
    }

    @Test
    void shouldThrowErrorWhenFetchOrderDetailsFails() throws Exception {
        Order order = new Order("order123", "user123", "User: user123");
        mockHttpResponse("error", 500);

        assertThatThrownBy(() -> processOrder.processOrder(order))
                .isInstanceOf(OrderProcessingException.class)
                .hasMessageContaining("Failed to fetch order order123");
    }

    @Test
    void shouldThrowWhenPostSlipFails() throws Exception {
        Order order = new Order("order123", "user123", "User: user123");

        mockHttpResponse("", 200);
        mockHttpResponse("", 500); // post slip fails

        assertThatThrownBy(() -> processOrder.processOrder(order))
                .isInstanceOf(OrderProcessingException.class)
                .hasMessageContaining("Failed posting slip");
    }

    @Test
    void safePeekBodyShouldReturnTrimmed() throws IOException {
        Response response = mock(Response.class);
        ResponseBody responseBody = ResponseBody.create("   lots   of    spaces    ", MediaType.parse("application/json"));
        when(response.peekBody(2048)).thenReturn(responseBody);

        String result = invokeSafePeekBody(response);
        assertThat(result).isEqualTo("lots of spaces");
    }

    private void mockHttpResponse(String bodyContent, int statusCode) throws IOException {
        ResponseBody body = ResponseBody.create(bodyContent, MediaType.parse("application/json"));
        Response response = new Response.Builder()
                .request(new Request.Builder().url("http://localhost").build())
                .protocol(Protocol.HTTP_1_1)
                .code(statusCode)
                .message("")
                .body(body)
                .build();

        when(client.newCall(any(Request.class))).thenReturn(call);
        when(call.execute()).thenReturn(response);
    }

    private String invokeSafePeekBody(Response response) {
        try {
            var method = ProcessOrder.class.getDeclaredMethod("safePeekBody", Response.class);
            method.setAccessible(true);
            return (String) method.invoke(null, response);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}