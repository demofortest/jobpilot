package dev.jobpilot;

import dev.jobpilot.EmployerFeeds.Board;
import dev.jobpilot.EmployerFeeds.Posting;
import dev.jobpilot.EmployerFeeds.Provider;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class LicensedJobFeeds {
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final List<Board> SOURCES = List.of(
        new Board(Provider.LINKEDIN, "licensed", "LinkedIn"),
        new Board(Provider.NAUKRI, "licensed", "Naukri")
    );

    private final ObjectMapper json;
    private final Map<Provider, Feed> feeds;
    private final HttpClient client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    LicensedJobFeeds(ObjectMapper json,
                    @Value("${JOBPILOT_LINKEDIN_FEED_URL:}") String linkedinUrl,
                    @Value("${JOBPILOT_LINKEDIN_FEED_TOKEN:}") String linkedinToken,
                    @Value("${JOBPILOT_NAUKRI_FEED_URL:}") String naukriUrl,
                    @Value("${JOBPILOT_NAUKRI_FEED_TOKEN:}") String naukriToken) {
        this.json = json;
        feeds = Map.of(Provider.LINKEDIN, new Feed(linkedinUrl.strip(), linkedinToken.strip()),
                       Provider.NAUKRI, new Feed(naukriUrl.strip(), naukriToken.strip()));
    }

    List<Board> configuredBoards() {
        return SOURCES.stream().filter(board -> !feeds.get(board.provider()).url().isEmpty()).toList();
    }

    List<String> unconfiguredSources() {
        return SOURCES.stream().filter(board -> feeds.get(board.provider()).url().isEmpty())
            .map(board -> board.provider().name()).toList();
    }

    List<Posting> postings(Provider provider) {
        Feed feed = feeds.get(provider);
        HttpRequest.Builder request = HttpRequest.newBuilder(httpsUrl(feed.url()))
            .timeout(Duration.ofSeconds(12)).header("Accept", "application/json").GET();
        if (feed.token().chars().anyMatch(value -> value < 33 || value > 126)) {
            throw new IllegalStateException("Invalid licensed job feed token.");
        }
        if (!feed.token().isEmpty()) request.header("Authorization", "Bearer " + feed.token());
        HttpResponse<byte[]> response;
        try {
            response = client.send(request.build(), info -> {
                if (info.statusCode() != 200) return HttpResponse.BodySubscribers.replacing(new byte[0]);
                if (info.headers().firstValueAsLong("Content-Length").orElse(0) > MAX_BYTES) {
                    throw new IllegalStateException("Licensed job feed exceeds the supported size.");
                }
                return HttpResponse.BodySubscribers.ofByteArray();
            });
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Licensed job feed request was interrupted.");
        } catch (IOException exception) {
            throw new IllegalStateException("Could not reach licensed job feed.");
        }
        if (response.statusCode() != 200) {
            throw new IllegalStateException("Licensed job feed returned HTTP " + response.statusCode() + ".");
        }
        if (response.body().length > MAX_BYTES) throw new IllegalStateException("Licensed job feed exceeds the supported size.");
        return readSnapshot(response.body());
    }

    private List<Posting> readSnapshot(byte[] body) {
        JsonNode snapshot;
        try {
            snapshot = json.readTree(body);
        } catch (RuntimeException exception) {
            throw new IllegalStateException("Expected a licensed JSON job feed.");
        }
        if (snapshot == null || !snapshot.path("jobs").isArray()
                || snapshot.path("hasMore").asBoolean() || !snapshot.path("nextCursor").asText("").isBlank()) {
            throw new IllegalStateException("Expected a complete licensed job snapshot.");
        }
        List<Posting> jobs = new ArrayList<>();
        Instant now = Instant.now();
        for (JsonNode row : snapshot.path("jobs")) {
            if (!row.path("active").asBoolean(true) || expired(row.path("expiresAt").asText(""), now)) continue;
            String title = required(row, "title", 160);
            String company = required(row, "company", 100);
            String url = httpsUrl(required(row, "url", 2048)).toString();
            String location = row.path("location").asText("").strip();
            if (row.path("remote").asBoolean() && !location.toLowerCase(java.util.Locale.ROOT).contains("remote")) {
                location = location.isBlank() ? "Remote" : location + " · Remote";
            }
            jobs.add(new Posting(title, location, url, row.path("description").asText(""), false, company));
        }
        return List.copyOf(jobs);
    }

    private boolean expired(String value, Instant now) {
        if (value.isBlank()) return false;
        try {
            return !Instant.parse(value).isAfter(now);
        } catch (DateTimeParseException exception) {
            throw new IllegalStateException("Expected an ISO timestamp for the listing expiry.");
        }
    }

    private String required(JsonNode row, String field, int maximum) {
        JsonNode value = row.path(field);
        String result = value.asText("").strip();
        if (!value.isTextual() || result.isBlank() || result.length() > maximum) {
            throw new IllegalStateException("Licensed job feed contains an invalid " + field + ".");
        }
        return result;
    }

    private URI httpsUrl(String value) {
        try {
            URI uri = URI.create(value);
            if ("https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null) return uri;
        } catch (IllegalArgumentException ignored) {
            // The configured URL may contain credentials. Keep it out of the error.
        }
        throw new IllegalStateException("Expected an HTTPS URL in the licensed job feed configuration or listing.");
    }

    private record Feed(String url, String token) {}
}
