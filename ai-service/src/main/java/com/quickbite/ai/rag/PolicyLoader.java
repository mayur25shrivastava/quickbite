package com.quickbite.ai.rag;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

/**
 * Loads the policy documents ({@code classpath:policies/*.md}) into the knowledge base at every start. Unchanged documents
 * are skipped (same content hash), so a restart costs nothing. A failure (for example the embedding provider is down) is
 * logged and does not stop the service: menu answers still work, and the next start tries again.
 */
@Component
public class PolicyLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(PolicyLoader.class);

    private final IngestionService ingestion;

    public PolicyLoader(IngestionService ingestion) {
        this.ingestion = ingestion;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath:policies/*.md");
        for (Resource file : files) {
            String name = file.getFilename();
            try {
                String text = new String(file.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
                ingestion.ingestDocument(name, titleOf(name, text), body(text));
                log.info("Policy document indexed: {}", name);
            } catch (RuntimeException e) {
                log.warn("Could not index policy document {}: {}", name, e.getMessage());
            }
        }
    }

    /** The first "# Heading" line, or the file name. */
    static String titleOf(String fileName, String text) {
        for (String line : text.split("\\R")) {
            if (line.startsWith("# ")) {
                return line.substring(2).trim();
            }
        }
        return fileName;
    }

    /** The text without its first heading line. */
    static String body(String text) {
        return text.replaceFirst("^#\\s+.*\\R+", "").trim();
    }
}
