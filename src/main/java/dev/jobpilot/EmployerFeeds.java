package dev.jobpilot;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.io.StringReader;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.stereotype.Service;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
class EmployerFeeds {
    enum Provider { GREENHOUSE, LEVER, ASHBY, WORKABLE, WE_WORK_REMOTELY, JOBICY, LINKEDIN, NAUKRI }

    record Board(Provider provider, String slug, String company) {}

    record Posting(String title, String location, String url, String content, boolean html, String employer) {
        Posting(String title, String location, String url, String content, boolean html) {
            this(title, location, url, content, html, "");
        }
    }

    private record Cached(Instant expiresAt, List<Posting> postings) {}

    private final Greenhouse greenhouse;
    private final ObjectMapper json;
    private final LicensedJobFeeds licensed;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(5)).build();
    private final Map<Board, Cached> cache = new ConcurrentHashMap<>();
    private final Map<Board, ReentrantLock> locks = new ConcurrentHashMap<>();
    private final Map<Board, Instant> retryAfter = new ConcurrentHashMap<>();
    private final Semaphore greenhouseRequests = new Semaphore(6, true);

    EmployerFeeds(Greenhouse greenhouse, ObjectMapper json, LicensedJobFeeds licensed) {
        this.greenhouse = greenhouse;
        this.json = json;
        this.licensed = licensed;
    }

    List<Posting> postings(Board board) {
        var lock = locks.computeIfAbsent(board, ignored -> new ReentrantLock());
        lock.lock();
        try {
            Cached saved = cache.get(board);
            Instant now = Instant.now();
            if (saved != null && saved.expiresAt().isAfter(now)) return saved.postings();
            if (retryAfter.getOrDefault(board, Instant.EPOCH).isAfter(now)) {
                throw new IllegalStateException("Feed is waiting to retry.");
            }
            try {
                List<Posting> postings = refresh(board).stream()
                    .filter(job -> !job.title().isBlank() && job.url().startsWith("https://"))
                    .toList();
                long ttlSeconds = board.provider() == Provider.JOBICY ? 3600 : 300;
                cache.put(board, new Cached(Instant.now().plusSeconds(ttlSeconds), postings));
                retryAfter.remove(board);
                return postings;
            } catch (RuntimeException exception) {
                retryAfter.put(board, Instant.now().plusSeconds(board.provider() == Provider.JOBICY ? 3600 : 45));
                throw exception;
            }
        } finally {
            lock.unlock();
        }
    }

    private List<Posting> refresh(Board board) {
        if (board.provider() == Provider.WE_WORK_REMOTELY) return remoteRss();
        if (board.provider() == Provider.JOBICY) return jobicy();
        if (board.provider() == Provider.LINKEDIN || board.provider() == Provider.NAUKRI) return licensed.postings(board.provider());
        JsonNode rows = switch (board.provider()) {
            case GREENHOUSE -> greenhousePostings(board.slug());
            case LEVER -> fetch("https://api.lever.co/v0/postings/" + board.slug() + "?mode=json");
            case ASHBY -> fetch("https://api.ashbyhq.com/posting-api/job-board/" + board.slug()).path("jobs");
            case WORKABLE -> fetch("https://www.workable.com/api/accounts/" + board.slug() + "?details=true").path("jobs");
            case WE_WORK_REMOTELY, JOBICY, LINKEDIN, NAUKRI -> throw new IllegalStateException("Expected an employer feed.");
        };
        if (!rows.isArray()) throw new IllegalStateException("Unexpected job feed.");
        return rows.valueStream().map(row -> posting(board.provider(), row)).toList();
    }

    private JsonNode greenhousePostings(String slug) {
        try {
            greenhouseRequests.acquire();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Job feed interrupted.", exception);
        }
        try {
            return greenhouse.postings(slug, false);
        } finally {
            greenhouseRequests.release();
        }
    }

    String text(Posting posting) {
        return posting.html() ? greenhouse.plainText(posting.content()) : posting.content();
    }

    private JsonNode fetch(String url) {
        return json.readTree(fetchBody(url));
    }

    private String fetchBody(String url) {
        var request = http.sendAsync(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(18)).GET().build(),
            HttpResponse.BodyHandlers.ofString());
        try {
            var response = request.get(20, TimeUnit.SECONDS);
            if (response.statusCode() != 200) throw new IllegalStateException("Job feed returned HTTP " + response.statusCode() + ".");
            return response.body();
        } catch (InterruptedException exception) {
            request.cancel(true);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Job feed interrupted.", exception);
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException exception) {
            request.cancel(true);
            throw new IllegalStateException("Job feed unavailable.", exception);
        }
    }

    private Posting posting(Provider provider, JsonNode row) {
        return switch (provider) {
            case GREENHOUSE -> new Posting(row.path("title").asText(), row.path("location").path("name").asText(),
                row.path("absolute_url").asText(), row.path("content").asText(), true);
            case LEVER -> {
                String workplace = row.path("workplaceType").asText();
                String location = row.path("categories").path("location").asText();
                var additional = row.path("categories").path("allLocations");
                if (additional.isArray() && !additional.isEmpty()) {
                    location = additional.valueStream().map(JsonNode::asText).distinct().collect(java.util.stream.Collectors.joining(" · "));
                }
                StringBuilder description = new StringBuilder(row.path("descriptionPlain").asText());
                for (JsonNode list : row.path("lists")) {
                    description.append('\n').append(greenhouse.plainText(list.path("content").asText()));
                }
                yield new Posting(row.path("text").asText(), withRemote(location, "remote".equalsIgnoreCase(workplace)),
                    row.path("applyUrl").asText(row.path("hostedUrl").asText()), description.toString(), false);
            }
            case ASHBY -> {
                String location = row.path("location").asText();
                for (JsonNode secondary : row.path("secondaryLocations")) {
                    String extra = secondary.path("location").asText();
                    if (!extra.isBlank() && !location.contains(extra)) location += " · " + extra;
                }
                yield new Posting(row.path("title").asText(), withRemote(location, row.path("isRemote").asBoolean()),
                    row.path("applyUrl").asText(row.path("jobUrl").asText()), row.path("descriptionPlain").asText(), false);
            }
            case WORKABLE -> {
                String location = row.path("locations").valueStream().filter(item -> !item.path("hidden").asBoolean())
                    .map(item -> location(item.path("city").asText(), item.path("region").asText(), item.path("country").asText()))
                    .filter(value -> !value.isBlank()).distinct().collect(java.util.stream.Collectors.joining(" · "));
                if (location.isBlank()) location = location(row.path("city").asText(), row.path("state").asText(), row.path("country").asText());
                boolean remote = row.path("telecommuting").asText().equalsIgnoreCase("true");
                yield new Posting(row.path("title").asText(), withRemote(location, remote),
                    row.path("application_url").asText(row.path("url").asText()), row.path("description").asText(), true);
            }
            case JOBICY -> new Posting(row.path("jobTitle").asText(), withRemote(row.path("jobGeo").asText(), true),
                row.path("url").asText(), row.path("jobDescription").asText(row.path("jobExcerpt").asText()),
                true, row.path("companyName").asText());
            case WE_WORK_REMOTELY, LINKEDIN, NAUKRI -> throw new IllegalArgumentException("Expected an employer or Jobicy record.");
        };
    }

    private List<Posting> jobicy() {
        String base = "https://jobicy.com/api/jobs?count=100&geo=anywhere,india";
        List<Posting> jobs = new ArrayList<>();
        var seenCursors = new HashSet<String>();
        String next = "";
        do {
            JsonNode page = fetch(base + (next.isEmpty() ? "" : "&cursor=" + URLEncoder.encode(next, StandardCharsets.UTF_8)));
            JsonNode rows = page.path("jobs");
            if (!rows.isArray()) throw new IllegalStateException("Unexpected Jobicy feed.");
            rows.valueStream().filter(row -> fresh(row.path("expiryDate").asText(), DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                .map(row -> posting(Provider.JOBICY, row)).forEach(jobs::add);
            JsonNode cursor = page.path("nextCursor");
            next = cursor.isTextual() ? cursor.asText() : "";
            if (!next.isEmpty() && (!seenCursors.add(next) || seenCursors.size() > 25)) {
                throw new IllegalStateException("Jobicy pagination did not finish.");
            }
        } while (!next.isEmpty());
        return jobs;
    }

    private List<Posting> remoteRss() {
        String xml = fetchBody("https://weworkremotely.com/remote-jobs.rss");
        List<Posting> jobs = new ArrayList<>();
        try {
            var factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            var document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
            if (!document.getDocumentElement().getTagName().equals("rss")) {
                throw new IllegalStateException("Expected a remote jobs RSS feed.");
            }
            var items = document.getElementsByTagName("item");
            for (int index = 0; index < items.getLength(); index++) {
                Element item = (Element) items.item(index);
                if (!fresh(xmlText(item, "expires_at"), DateTimeFormatter.RFC_1123_DATE_TIME)) continue;
                String[] title = xmlText(item, "title").split(":\\s+", 2);
                String role = title.length == 2 ? title[1] : title[0];
                String employer = title.length == 2 ? title[0] : "";
                String region = location(xmlText(item, "region"), xmlText(item, "country"), xmlText(item, "state"));
                jobs.add(new Posting(role, withRemote(region, true), xmlText(item, "link"),
                    xmlText(item, "description") + "\n" + xmlText(item, "skills"), true, employer));
            }
        } catch (Exception exception) {
            throw new IllegalStateException("Could not read We Work Remotely’s feed.", exception);
        }
        return jobs;
    }

    private String xmlText(Element item, String tag) {
        var fields = item.getElementsByTagName(tag);
        return fields.getLength() == 0 ? "" : fields.item(0).getTextContent().strip();
    }

    private boolean fresh(String expiry, DateTimeFormatter format) {
        if (expiry.isBlank()) return true;
        try { return ZonedDateTime.parse(expiry, format).toInstant().isAfter(Instant.now()); }
        catch (DateTimeParseException ignored) { return true; }
    }

    private String location(String... parts) {
        return java.util.Arrays.stream(parts).filter(part -> !part.isBlank()).distinct()
            .collect(java.util.stream.Collectors.joining(", "));
    }

    private String withRemote(String location, boolean remote) {
        if (!remote || location.toLowerCase(java.util.Locale.ROOT).contains("remote")) return location;
        return location.isBlank() ? "Remote" : location + " · Remote";
    }
}
