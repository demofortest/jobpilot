package dev.jobpilot;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import dev.jobpilot.EmployerFeeds.Board;
import dev.jobpilot.EmployerFeeds.Posting;
import static dev.jobpilot.EmployerFeeds.Provider.*;

@RestController
class VacancyFinder {
    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(VacancyFinder.class);
    private static final int PAGE_SIZE = 30;
    private static final List<Board> BOARDS = List.of(
        new Board(GREENHOUSE, "cloudflare", "Cloudflare"), new Board(GREENHOUSE, "gitlab", "GitLab"),
        new Board(GREENHOUSE, "canonical", "Canonical"), new Board(GREENHOUSE, "stripe", "Stripe"),
        new Board(GREENHOUSE, "pubmatic", "PubMatic"), new Board(GREENHOUSE, "okta", "Okta"),
        new Board(GREENHOUSE, "mongodb", "MongoDB"), new Board(GREENHOUSE, "twilio", "Twilio"),
        new Board(GREENHOUSE, "zscaler", "Zscaler"), new Board(GREENHOUSE, "rubrik", "Rubrik"),
        new Board(GREENHOUSE, "databricks", "Databricks"), new Board(GREENHOUSE, "elastic", "Elastic"),
        new Board(GREENHOUSE, "newrelic", "New Relic"), new Board(GREENHOUSE, "fivetran", "Fivetran"),
        new Board(GREENHOUSE, "sumologic", "Sumo Logic"), new Board(GREENHOUSE, "airbnb", "Airbnb"),
        new Board(GREENHOUSE, "mixpanel", "Mixpanel"), new Board(GREENHOUSE, "datadog", "Datadog"),
        new Board(GREENHOUSE, "teikametrics", "Teikametrics"), new Board(GREENHOUSE, "netskope", "Netskope"),
        new Board(LEVER, "jumpcloud", "JumpCloud"), new Board(ASHBY, "atlan", "Atlan"),
        new Board(ASHBY, "supabase", "Supabase"), new Board(ASHBY, "ashby", "Ashby"),
        new Board(ASHBY, "vanta", "Vanta"), new Board(ASHBY, "temporal", "Temporal"),
        new Board(ASHBY, "posthog", "PostHog"), new Board(ASHBY, "zapier", "Zapier"),
        new Board(WORKABLE, "prox-works", "Proximity Works"), new Board(WORKABLE, "lokal-app", "Lokal"),
        new Board(WE_WORK_REMOTELY, "remote-jobs", "We Work Remotely"), new Board(JOBICY, "remote-jobs", "Jobicy"));
    private static final Pattern INDIA = Pattern.compile(
        "\\b(?:india|bengaluru|bangalore|mumbai|pune|chennai|hyderabad|delhi|noida|gurugram|gurgaon|kolkata|kochi|ahmedabad|indore|jaipur|nagpur|coimbatore|mohali|chandigarh|visakhapatnam|vadodara|thiruvananthapuram)\\b");
    private static final Pattern REMOTE = Pattern.compile("\\b(?:remote|distributed|worldwide|work from home)\\b");
    private static final Pattern WORLDWIDE = Pattern.compile("\\b(?:worldwide|anywhere in the world|work from anywhere)\\b|^anywhere(?: remote)?$");
    private static final Pattern STACK_TERMS = Pattern.compile("\\b(?:spring[ -]?boot|java|angular)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern YEARS = Pattern.compile(
        "(?:\\b\\d+\\s*\\+?\\s*(?:(?:[-–]|to)\\s*\\d+\\s*\\+?\\s*)?years?\\b|\\byears? of (?:relevant |professional |work |hands.on )?experience\\b)",
        Pattern.CASE_INSENSITIVE);
    private static final Pattern SKILLS = Pattern.compile(
        "\\b(?:experience(?: (?:with|in|using|working|building|developing))?|proficien\\w*|knowledge|familiarity|expertise|skilled|skills|certification|degree)\\b",
        Pattern.CASE_INSENSITIVE);
    private final EmployerFeeds feeds;
    private final List<Board> boards;
    private final List<String> unconfiguredSources;

    VacancyFinder(EmployerFeeds feeds, LicensedJobFeeds licensed) {
        this.feeds = feeds;
        this.boards = java.util.stream.Stream.concat(BOARDS.stream(), licensed.configuredBoards().stream()).toList();
        this.unconfiguredSources = licensed.unconfiguredSources();
    }

    @GetMapping("/api/vacancies")
    SearchResult find(@RequestParam(defaultValue = "") String role, @RequestParam(defaultValue = "") String location,
                      @RequestParam(defaultValue = "") String skills,
                      @RequestParam(required = false) Double years,
                      @RequestParam(defaultValue = "") String workMode,
                      @RequestParam(defaultValue = "false") boolean allSkills,
                      @RequestParam(defaultValue = "0") int page,
                      @RequestParam(defaultValue = "false") boolean allResults) {
        if (role.length() > 80 || location.length() > 80 || skills.length() > 240 || workMode.length() > 16) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use up to 80 characters for title or location and 240 for skills.");
        }
        var roleSkills = STACK_TERMS.matcher(role).results().map(match -> match.group()).toList();
        String roleWithoutSkills = STACK_TERMS.matcher(role).replaceAll(" ");
        String query = normalize(roleWithoutSkills).replaceAll("\\band\\b", "").replaceAll(" +", " ").strip();
        if (query.equals("ca")) query = "accountant";
        final String titleQuery = query;
        List<Skill> requested = java.util.stream.Stream.concat(roleSkills.stream(),
                Arrays.stream(skills.split("(?i)[,;]|\\s+and\\s+")).flatMap(this::skillTerms))
            .map(String::strip).filter(value -> value.codePoints().anyMatch(Character::isLetterOrDigit))
            .map(value -> value.toLowerCase(Locale.ROOT).replaceAll("^spring[ -]?boot$", "spring boot"))
            .distinct().map(this::skill).toList();
        String mode = normalize(workMode);
        if (!mode.isBlank() && !List.of("remote", "hybrid", "onsite").contains(mode)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose remote, hybrid, or onsite work, or leave it blank.");
        }
        if (requested.size() > 10) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter up to 10 skills.");
        if (years != null && (!Double.isFinite(years) || years < 0 || years > 60)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter experience from 0 to 60 years.");
        }
        if (page < 0 || page > 500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid page.");
        String place = normalize(location);
        List<BoardResult> results;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var searches = boards.stream().map(board -> CompletableFuture.supplyAsync(
                () -> search(board, titleQuery, place, mode, requested, years, allSkills), executor)).toList();
            results = searches.stream().map(CompletableFuture::join).toList();
        }
        Map<String, Ranked> unique = new java.util.LinkedHashMap<>();
        results.stream().flatMap(result -> result.matches().stream())
            .sorted(Comparator.comparingInt(Ranked::score).reversed()
                .thenComparing(item -> item.job().company()).thenComparing(item -> item.job().title())
                .thenComparing(item -> item.job().url()))
            .forEach(item -> unique.putIfAbsent(postingKey(item.job().url()), item));
        List<Ranked> ordered = interleaveEmployers(unique.values());
        var selected = ordered.stream();
        if (!allResults) selected = selected.skip((long) page * PAGE_SIZE).limit(PAGE_SIZE);
        List<Vacancy> vacancies = selected.map(this::details).toList();
        return new SearchResult(vacancies, boards.size(),
            results.stream().filter(result -> !result.available()).map(result -> result.board().company()).toList(),
            ordered.size(), !allResults && ((long) page + 1) * PAGE_SIZE < ordered.size(), coverage(results, ordered), unconfiguredSources);
    }

    private List<SourceCoverage> coverage(List<BoardResult> results, List<Ranked> ordered) {
        return Arrays.stream(EmployerFeeds.Provider.values()).map(provider -> {
            var boards = results.stream().filter(result -> result.board().provider() == provider).toList();
            long available = boards.stream().filter(BoardResult::available).count();
            long matches = ordered.stream().filter(result -> result.job().source().equals(provider.name())).count();
            return new SourceCoverage(provider.name(), boards.size(), available, matches);
        }).filter(source -> source.feeds() > 0).toList();
    }

    static String postingKey(String url) {
        int fragment = url.indexOf('#');
        String link = fragment < 0 ? url : url.substring(0, fragment);
        int queryStart = link.indexOf('?');
        if (queryStart < 0) return link;

        // Some employer sites use a shared path and identify each vacancy in the query string.
        String query = Arrays.stream(link.substring(queryStart + 1).split("&"))
            .filter(parameter -> !parameter.isBlank())
            .filter(parameter -> {
                String name = parameter.split("=", 2)[0].toLowerCase(Locale.ROOT);
                return !name.startsWith("utm_") && !name.equals("gh_src")
                    && !name.equals("gclid") && !name.equals("fbclid");
            })
            .sorted()
            .collect(java.util.stream.Collectors.joining("&"));
        String path = link.substring(0, queryStart);
        return query.isEmpty() ? path : path + "?" + query;
    }

    private List<Ranked> interleaveEmployers(java.util.Collection<Ranked> matches) {
        Map<Integer, Map<String, java.util.ArrayDeque<Ranked>>> scores = new java.util.LinkedHashMap<>();
        for (Ranked match : matches) {
            scores.computeIfAbsent(match.score(), ignored -> new java.util.LinkedHashMap<>())
                .computeIfAbsent(match.job().company(), ignored -> new java.util.ArrayDeque<>()).add(match);
        }
        List<Ranked> ordered = new java.util.ArrayList<>(matches.size());
        for (var employers : scores.values()) {
            var rotation = new java.util.ArrayDeque<>(employers.values());
            while (!rotation.isEmpty()) {
                var jobs = rotation.removeFirst();
                ordered.add(jobs.removeFirst());
                if (!jobs.isEmpty()) rotation.addLast(jobs);
            }
        }
        return ordered;
    }

    private BoardResult search(Board board, String query, String place, String workMode, List<Skill> requested, Double years, boolean allSkills) {
        try {
            List<Ranked> matches = new java.util.ArrayList<>();
            for (Posting posting : feeds.postings(board)) {
                String title = posting.title();
                String location = normalize(posting.location());
                boolean inIndia = INDIA.matcher(location).find();
                boolean remote = REMOTE.matcher(location).find();
                if (!matchesLocation(location, place, inIndia, remote)) continue;
                if (!workMode.isBlank() && !matchesWorkMode(location, workMode)) continue;
                int score = rank(normalize(title), query);
                if (score == 0 && requested.isEmpty()) continue;
                String text = null;
                List<String> matchedSkills = List.of();
                if (!requested.isEmpty()) {
                    String raw = (title + " " + posting.content()).toLowerCase(Locale.ROOT);
                    if (requested.stream().noneMatch(skill -> raw.contains(skill.hint()))) continue;
                    text = feeds.text(posting);
                    String searchable = title + " " + text;
                    matchedSkills = requested.stream().filter(skill -> skill.pattern().matcher(searchable).find())
                        .map(Skill::name).toList();
                    if (matchedSkills.isEmpty() || (allSkills && matchedSkills.size() != requested.size())) continue;
                }
                ExperienceRange experience = null;
                if (years != null) {
                    if (text == null) text = feeds.text(posting);
                    experience = ExperienceRange.from(text);
                    if (experience == null || !experience.includes(years)) continue;
                }
                String employer = posting.employer().isBlank() ? board.company() : posting.employer();
                Vacancy vacancy = new Vacancy(title, employer, posting.location(), posting.url(),
                    List.of(), List.of(), matchedSkills, experience == null ? null : experience.label(), board.provider().name());
                int locationScore = place.isBlank() ? (inIndia ? 5 : 0) + (remote ? 4 : 0) : 0;
                matches.add(new Ranked(vacancy, posting, text, experience, score + matchedSkills.size() * 20 + locationScore));
            }
            return new BoardResult(board, true, matches);
        } catch (RuntimeException exception) {
            LOG.warn("Vacancy feed {} unavailable: {}", board.company(), exception.getMessage());
            return new BoardResult(board, false, List.of());
        }
    }

    private boolean matchesLocation(String location, String place, boolean inIndia, boolean remote) {
        if (place.isBlank()) return true;
        if ("india".equals(place)) return inIndia;
        if ("india or worldwide".equals(place)) return inIndia || (remote && WORLDWIDE.matcher(location).find());
        if ("remote".equals(place)) return remote;
        if ("india remote".equals(place) || "remote india".equals(place)) return inIndia && remote;
        if ("bengaluru".equals(place) || "bangalore".equals(place)) {
            return location.contains("bengaluru") || location.contains("bangalore");
        }
        return location.contains(place);
    }

    private boolean matchesWorkMode(String location, String mode) {
        return switch (mode) {
            case "remote" -> REMOTE.matcher(location).find();
            case "hybrid" -> location.contains("hybrid");
            case "onsite" -> location.contains("onsite") || location.contains("on site") || location.contains("office");
            default -> true;
        };
    }

    private Vacancy details(Ranked ranked) {
        Vacancy job = ranked.job();
        String text = ranked.parsed() == null ? feeds.text(ranked.posting()) : ranked.parsed();
        List<String> lines = text.lines().map(String::strip).filter(line -> !line.isBlank()).distinct().toList();
        ExperienceRange range = ranked.experience() == null ? ExperienceRange.from(text) : ranked.experience();
        List<String> years = lines.stream().filter(line -> YEARS.matcher(line).find() && SKILLS.matcher(line).find())
            .map(this::experienceExcerpt).limit(3).toList();
        List<Skill> matched = job.matchedSkills().stream().map(this::skill).toList();
        List<String> skills = lines.stream().filter(line -> !YEARS.matcher(line).find()
            && line.length() <= 480 && ((line.length() > 40 && SKILLS.matcher(line).find())
                || matched.stream().anyMatch(skill -> skill.pattern().matcher(line).find())))
            .sorted(Comparator.comparing((String line) ->
                matched.stream().noneMatch(skill -> skill.pattern().matcher(line).find())))
            .map(this::excerpt).limit(5).toList();
        if (skills.isEmpty()) skills = years;
        return new Vacancy(job.title(), job.company(), job.location(), job.url(), years, skills,
            job.matchedSkills(), range == null ? null : range.label(), job.source());
    }

    private java.util.stream.Stream<String> skillTerms(String value) {
        if (STACK_TERMS.matcher(value).replaceAll("").isBlank()) {
            return STACK_TERMS.matcher(value).results().map(match -> match.group());
        }
        return java.util.stream.Stream.of(value);
    }

    private Skill skill(String input) {
        String normalized = input.toLowerCase(Locale.ROOT);
        String phrase = Arrays.stream(normalized.split("\\s+")).map(Pattern::quote)
            .collect(java.util.stream.Collectors.joining("\\s+"));
        if (normalized.equals("springboot") || normalized.equals("spring boot")) phrase = "spring\\s*boot";
        String hint = normalized.equals("springboot") ? "spring" : normalized.split("\\s+")[0];
        return new Skill(normalized, hint, Pattern.compile(
            "(?<![\\p{L}\\p{N}_+#])" + phrase + "(?![\\p{L}\\p{N}_+#])", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE));
    }

    private int rank(String title, String query) {
        if (query.isBlank()) return 1;
        if (title.equals(query)) return 3;
        if ((" " + title + " ").contains(" " + query + " ")) return 2;
        var words = Arrays.asList(title.split(" "));
        return Arrays.stream(query.split(" ")).allMatch(words::contains) ? 1 : 0;
    }

    private static String normalize(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("\\bfront[- ]end\\b", "frontend")
            .replaceAll("\\bback[- ]end\\b", "backend").replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    private String experienceExcerpt(String line) {
        var years = YEARS.matcher(line);
        if (!years.find() || line.length() <= 280) return excerpt(line);
        int start = Math.max(0, years.start() - 95);
        return (start == 0 ? "" : "…") + excerpt(line.substring(start));
    }

    private String excerpt(String text) {
        return text.length() <= 280 ? text : text.substring(0, 277).stripTrailing() + "…";
    }

    record Skill(String name, String hint, Pattern pattern) {}
    record Ranked(Vacancy job, Posting posting, String parsed, ExperienceRange experience, int score) {}
    record BoardResult(Board board, boolean available, List<Ranked> matches) {}
    record Vacancy(String title, String company, String location, String url, List<String> experience,
                   List<String> skills, List<String> matchedSkills, String experienceRange, String source) {}
    record SourceCoverage(String source, int feeds, long availableFeeds, long matches) {}
    record SearchResult(List<Vacancy> vacancies, int boardCount, List<String> unavailableBoards,
                        int total, boolean hasMore, List<SourceCoverage> coverage, List<String> unconfiguredSources) {}
}
