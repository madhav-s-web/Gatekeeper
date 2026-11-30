package in.coderarmy.gatekeeper.gateway.service;

import in.coderarmy.gatekeeper.gateway.client.ManagementApiClient;
import in.coderarmy.gatekeeper.gateway.dto.GatewayRoute;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Loads active routes from API Management at startup, every 30 seconds, and whenever a Kafka event arrives.
 * If API Management is down, the gateway keeps serving the routes it already has instead of crashing.
 */
@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(GatewayConfigurationLoader.class);

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;
    private final int firstLoadAttempts;
    private final long retryPauseMs;
    private volatile boolean loaded;
    private volatile long lastFailureAt;

    @Autowired
    public GatewayConfigurationLoader(ManagementApiClient managementApiClient,
                                      RouteRegistry routeRegistry,
                                      @Value("${gateway.first-load-attempts:3}") int firstLoadAttempts,
                                      @Value("${gateway.first-load-retry-pause-ms:2000}") long retryPauseMs) {

        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
        this.firstLoadAttempts = Math.max(firstLoadAttempts, 1);
        this.retryPauseMs = Math.max(retryPauseMs, 0);
    }

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient, RouteRegistry routeRegistry) {
        this(managementApiClient, routeRegistry, 1, 0);
    }

    @Override
    public void run(ApplicationArguments arguments) {
        loadWithRetries();
    }

    /**
     * Called before routing a request. Right after a cold start (e.g. a serverless instance waking up)
     * the web server can accept a request before the routes are loaded, and API Management may itself be
     * waking up. This makes that request wait for the routes (a few attempts) instead of getting a
     * misleading 404. After the first successful load it is a no-op.
     */
    public void ensureLoaded() {
        if(loaded) {
            return;
        }
        synchronized(this) {
            // Concurrent requests share one load; after a failed round, try again at most every 5 seconds.
            if(!loaded && System.currentTimeMillis() - lastFailureAt > 5000) {
                loadWithRetries();
            }
        }
    }

    /** True once routes were loaded at least once (an empty list from API Management counts as loaded). */
    public boolean isLoaded() {
        return loaded;
    }

    @Scheduled(fixedDelayString = "${gateway.refresh-interval-ms:30000}", initialDelayString = "${gateway.refresh-interval-ms:30000}")
    public synchronized void refresh() {
        tryRefresh();
    }

    /** First load only: API Management may be asleep too, so give it a few chances to wake up. */
    private synchronized void loadWithRetries() {
        for(int attempt = 1; attempt <= firstLoadAttempts && !loaded; attempt++) {
            if(tryRefresh() || attempt == firstLoadAttempts) {
                return;
            }
            try {
                Thread.sleep(retryPauseMs);
            }
            catch(InterruptedException exception) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private boolean tryRefresh() {
        try {
            List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();
            routeRegistry.replaceAll(routes);
            loaded = true;
            return true;
        }
        catch(RuntimeException exception) {
            lastFailureAt = System.currentTimeMillis();
            log.warn("Could not refresh routes, keeping the {} routes already loaded: {}",
                    routeRegistry.size(), String.valueOf(exception));
            return false;
        }
    }
}
