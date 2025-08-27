package io.github.nikhil3456;

import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import org.jetbrains.annotations.NotNull;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.util.concurrent.*;

public class Main {
    String API_URL = "https://jsonplaceholder.typicode.com/posts";
    ObjectMapper objectMapper = new ObjectMapper();

    OkHttpClient client = new OkHttpClient.Builder()
            .connectTimeout(Duration.ofSeconds(3))
            .readTimeout(Duration.ofSeconds(10))
            .writeTimeout(Duration.ofSeconds(10))
            .callTimeout(Duration.ofSeconds(15))
            .retryOnConnectionFailure(true)
            .build();

    // If you keep a classic pool, create it with a named thread factory:
    ThreadFactory threadFactory = new ThreadFactory() {
        private final ThreadFactory def = Executors.defaultThreadFactory();
        private final Thread.UncaughtExceptionHandler ueh = (t, e) ->
                LoggerFactory.getLogger("Pool").error("Uncaught on {}", t.getName(), e);
        private int idx = 0;
        @Override
        public Thread newThread(@NotNull Runnable r) {
            Thread t = def.newThread(r);
            t.setName("order-worker-" + (++idx));
            t.setUncaughtExceptionHandler(ueh);
            t.setDaemon(true);
            return t;
        }
    };

    ThreadPoolExecutor executor = new ThreadPoolExecutor(
            8,
            64,
            60,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(1000), // larger & unbounded is often safer than CallerRunsPolicy here
            threadFactory
    );

    public static void main(String[] args) {
    }
}