package dev.jobpilot;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class Greenhouse {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .connectTimeout(Duration.ofSeconds(5)).build();
    private final Store store;
    private final ObjectMapper json;
    private final Map<String, CachedBoard> cache = new ConcurrentHashMap<>();

    Greenhouse(Store store, ObjectMapper json) {
        this.store = store;
        this.json = json;
    }

    int refresh(String owner, String board, String company, String keyword) {
        JsonNode postings = postings(board, false);
        List<Store.BoardJob> matching = new ArrayList<>();
        for (JsonNode job : postings) {
            if (!job.path("id").isIntegralNumber()) continue;
            String title = job.path("title").asText();
            String location = job.path("location").path("name").asText();
            if (!(title + " " + location).toLowerCase(Locale.ROOT).contains(keyword)) continue;
            String description = plainText(job.path("content").asText());
            String url = job.path("absolute_url").asText();
            if (title.isBlank() || description.isBlank() || !url.startsWith("https://") || url.length() > 2048) continue;
            matching.add(new Store.BoardJob(job.path("id").asText(), title, location, description, url));
            if (matching.size() == 30) break;
        }
        store.importBoard(owner, board, company, matching);
        return matching.size();
    }

    JsonNode postings(String board, boolean cacheable) {
        CachedBoard cached = cache.get(board);
        if (cached != null && cached.until().isAfter(Instant.now())) {
            return cached.postings();
        }
        URI endpoint = URI.create("https://boards-api.greenhouse.io/v1/boards/" + board + "/jobs?content=true");
        var request = http.sendAsync(HttpRequest.newBuilder(endpoint).timeout(Duration.ofSeconds(18)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> response;
        try {
            response = request.get(20, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            request.cancel(true);
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The import was interrupted.");
        } catch (ExecutionException | TimeoutException exception) {
            request.cancel(true);
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not reach Greenhouse. Please retry.");
        }
        if (response.statusCode() == 404) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Greenhouse board not found.");
        if (response.statusCode() != 200) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Greenhouse is temporarily unavailable.");
        JsonNode jobs = json.readTree(response.body()).path("jobs");
        if (!jobs.isArray()) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Greenhouse returned an unexpected response.");
        if (cacheable) {
            cache.put(board, new CachedBoard(Instant.now().plusSeconds(60), jobs));
        }
        return jobs;
    }

    private record CachedBoard(Instant until, JsonNode postings) {}

    String plainText(String value) {
        return stripTags(stripTags(value).replace("\n", "<br>"));
    }

    private String stripTags(String value) {
        StringBuilder text = new StringBuilder();
        try {
            new ParserDelegator().parse(new StringReader(value), new HTMLEditorKit.ParserCallback() {
                @Override public void handleSimpleTag(javax.swing.text.html.HTML.Tag tag, javax.swing.text.MutableAttributeSet attributes, int position) {
                    if (tag == javax.swing.text.html.HTML.Tag.BR) text.append('\n');
                }

                @Override public void handleEndTag(javax.swing.text.html.HTML.Tag tag, int position) {
                    if (tag.breaksFlow() || tag == javax.swing.text.html.HTML.Tag.LI) text.append('\n');
                }

                @Override public void handleText(char[] data, int position) {
                    if (!text.isEmpty() && text.charAt(text.length() - 1) != '\n') text.append(' ');
                    text.append(data);
                }
            }, true);
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not read the job descriptions.");
        }
        return text.toString().strip();
    }
}
