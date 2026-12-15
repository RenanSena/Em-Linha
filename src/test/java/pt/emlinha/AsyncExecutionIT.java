package pt.emlinha;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.scheduling.annotation.Async;

/** {@code @Async} runs on the Boot-configured executor, which uses virtual threads. */
@SpringBootTest
@Import({PostgisTestcontainer.class, AsyncExecutionIT.Config.class})
class AsyncExecutionIT {

    @TestConfiguration(proxyBeanMethods = false)
    static class Config {

        @Bean
        Probe probe() {
            return new Probe();
        }
    }

    static class Probe {

        @Async
        CompletableFuture<Thread> runningThread() {
            return CompletableFuture.completedFuture(Thread.currentThread());
        }
    }

    @Autowired
    private Probe probe;
    @Autowired
    private AsyncTaskExecutor applicationTaskExecutor;

    @Test
    void asyncMethodsRunOnVirtualThreadsOfTheApplicationExecutor() throws Exception {
        Thread thread = probe.runningThread().get();

        assertThat(thread).isNotSameAs(Thread.currentThread());
        assertThat(thread.isVirtual()).isTrue();
        assertThat(applicationTaskExecutor.getClass().getSimpleName()).isEqualTo("SimpleAsyncTaskExecutor");
    }
}
