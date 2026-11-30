package in.coderarmy.gatekeeper.gateway.controller;

import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * A small human-friendly page at the gateway's root, so a visitor opening the gateway URL sees what it does
 * instead of a 404. More specific than GatewayController's "/**", so Spring routes "/" here.
 */
@RestController
public class DemoPageController {

    private final String page;

    public DemoPageController() {
        try {
            page = new ClassPathResource("demo/index.html").getContentAsString(StandardCharsets.UTF_8);
        }
        catch(IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @GetMapping(value = "/", produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> home() {
        return ResponseEntity.ok(page);
    }
}
