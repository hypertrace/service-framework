package org.hypertrace.core.serviceframework;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.awaitility.Awaitility;
import org.hypertrace.core.serviceframework.config.ConfigClient;
import org.hypertrace.core.serviceframework.config.IntegrationTestConfigClientFactory;

/** Utility class used in Integration tests with helper methods to start/shutdown services */
public class IntegrationTestServerUtil {
  // The defaults. A check is one local HTTP call, so a test that starts and stops a service many
  // times can pass shorter ones to the methods that take them.
  private static final Duration DEFAULT_INITIAL_DELAY = Duration.ofMillis(1000L);
  private static final Duration DEFAULT_CHECK_INTERVAL = Duration.ofMillis(1000L);
  private static final long MAX_CHECK_DURATION_IN_MILLIS = 60000L;

  private static ExecutorService executorService;
  private static String[] services;

  public static void startServices(String[] services) {
    startServices(Optional.empty(), services, DEFAULT_INITIAL_DELAY, DEFAULT_CHECK_INTERVAL);
  }

  public static void startServices(String testName, String[] services) {
    startServices(Optional.of(testName), services, DEFAULT_INITIAL_DELAY, DEFAULT_CHECK_INTERVAL);
  }

  /**
   * As {@link #startServices(String[])}, with the wait before the first readiness check and the
   * time between checks set by the caller.
   */
  public static void startServices(
      String[] services, Duration initialDelay, Duration checkInterval) {
    startServices(Optional.empty(), services, initialDelay, checkInterval);
  }

  private static void startServices(
      Optional<String> testName, String[] services, Duration initialDelay, Duration checkInterval) {
    executorService = Executors.newFixedThreadPool(services.length);
    IntegrationTestServerUtil.services = services;
    for (String service : services) {
      executorService.submit(
          () -> {
            try {
              IntegrationTestServiceLauncher.launchService(testName, service);
            } catch (Throwable t) {
              System.out.println(
                  "Error starting the service with these message: " + t.getMessage());
            }
          });
      waitTillServerReady(service, initialDelay, checkInterval);
    }
  }

  public static void shutdownServices() {
    shutdownServices(DEFAULT_INITIAL_DELAY, DEFAULT_CHECK_INTERVAL);
  }

  /**
   * As {@link #shutdownServices()}, with the wait before the first check that the services are down
   * and the time between checks set by the caller.
   */
  public static void shutdownServices(Duration initialDelay, Duration checkInterval) {
    IntegrationTestServiceLauncher.shutdown();

    for (String service : services) {
      Awaitility.await()
          .pollInterval(checkInterval.toMillis(), TimeUnit.MILLISECONDS)
          .and()
          .pollDelay(initialDelay.toMillis(), TimeUnit.MILLISECONDS)
          .atMost(MAX_CHECK_DURATION_IN_MILLIS, TimeUnit.MILLISECONDS)
          .until(() -> !isServerReady(service));
    }
    executorService.shutdownNow();
  }

  private static void waitTillServerReady(
      String service, Duration initialDelay, Duration checkInterval) {
    Awaitility.await()
        .pollInterval(checkInterval.toMillis(), TimeUnit.MILLISECONDS)
        .and()
        .pollDelay(initialDelay.toMillis(), TimeUnit.MILLISECONDS)
        .atMost(MAX_CHECK_DURATION_IN_MILLIS, TimeUnit.MILLISECONDS)
        .until(() -> isServerReady(service));
  }

  private static boolean isServerReady(String service) {
    try {
      ConfigClient configClient =
          IntegrationTestConfigClientFactory.getConfigClientForService(service);
      int port = configClient.getConfig().getInt("service.admin.port");
      HttpClient client = HttpClient.newHttpClient();
      HttpRequest request =
          HttpRequest.newBuilder()
              .uri(URI.create(String.format("http://localhost:%d/health", port)))
              .build();

      HttpResponse<String> response = client.send(request, BodyHandlers.ofString());
      String responseBody = response.body();
      return response.statusCode() == 200 && "OK".equals(responseBody);
    } catch (IOException re) {
      return false;
    } catch (InterruptedException ie) {
      Thread.currentThread().interrupt();
    }
    return false;
  }
}
