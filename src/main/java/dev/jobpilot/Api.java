package dev.jobpilot;

import java.net.URI;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api")
class Api {
    private final Store store;
    private final Agent agent;
    private final Greenhouse greenhouse;

    Api(Store store, Agent agent, Greenhouse greenhouse) {
        this.store = store;
        this.agent = agent;
        this.greenhouse = greenhouse;
    }

    @GetMapping("/config")
    Map<String, Object> config() {
        return Map.of("liveAvailable", agent.available(), "sampleResume", Agent.SAMPLE_RESUME, "provider", agent.provider());
    }

    @GetMapping("/jobs")
    List<Map<String, Object>> jobs(@RequestAttribute(Visitor.ID) String owner) { return store.jobs(owner); }

    @GetMapping("/saved-vacancies")
    List<Map<String, Object>> savedVacancies(@RequestAttribute(Visitor.ID) String owner) { return store.savedVacancies(owner); }

    @PostMapping("/saved-vacancies")
    @ResponseStatus(CREATED)
    Map<String, Object> saveVacancy(@RequestAttribute(Visitor.ID) String owner, @RequestBody SavedVacancyInput input) {
        String url = required(input.url(), 2048, "Application URL");
        try {
            URI target = URI.create(url);
            if (!"https".equalsIgnoreCase(target.getScheme()) || target.getHost() == null || target.getUserInfo() != null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(BAD_REQUEST, "Enter a valid HTTPS application URL.");
        }
        String source = required(input.source(), 24, "Source");
        if (java.util.Arrays.stream(EmployerFeeds.Provider.values()).noneMatch(provider -> provider.name().equals(source))) {
            throw new ResponseStatusException(BAD_REQUEST, "Unsupported job source.");
        }
        return store.saveVacancy(owner, url, required(input.title(), 160, "Title"),
            required(input.company(), 100, "Company"), optional(input.location(), 500), source,
            optional(input.experienceRange(), 100));
    }

    @DeleteMapping("/saved-vacancies/{id}")
    @ResponseStatus(NO_CONTENT)
    void deleteSavedVacancy(@RequestAttribute(Visitor.ID) String owner, @PathVariable String id) {
        if (!id.matches("[0-9a-fA-F-]{36}")) throw new ResponseStatusException(BAD_REQUEST, "Invalid saved vacancy ID.");
        store.deleteSavedVacancy(owner, id);
    }

    @PostMapping("/jobs")
    @ResponseStatus(CREATED)
    void addJob(@RequestAttribute(Visitor.ID) String owner, @RequestBody JobInput input) {
        String url = input.url() == null || input.url().isBlank() ? null : required(input.url(), 2048, "URL");
        if (url != null) {
            try {
                URI target = URI.create(url);
                if (!"https".equalsIgnoreCase(target.getScheme()) || target.getHost() == null || target.getUserInfo() != null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException exception) {
                throw new ResponseStatusException(BAD_REQUEST, "Enter a valid HTTPS application URL.");
            }
        }
        store.addJob(owner, required(input.title(), 160, "Title"), required(input.company(), 100, "Company"),
            input.remote(), required(input.description(), 6500, "Description"), url);
    }

    @PostMapping("/jobs/import")
    Map<String, Integer> importJobs(@RequestAttribute(Visitor.ID) String owner, @RequestBody ImportInput input) {
        String board = required(input.board(), 80, "Board ID");
        if (!board.matches("[a-zA-Z0-9_-]+")) throw new ResponseStatusException(BAD_REQUEST, "Use a Greenhouse board ID, such as cloudflare.");
        String company = required(input.company(), 100, "Company");
        String keyword = required(input.keyword(), 80, "Keyword").toLowerCase(java.util.Locale.ROOT);
        return Map.of("imported", greenhouse.refresh(owner, board, company, keyword));
    }

    @GetMapping("/agent-runs")
    List<Map<String, Object>> runs(@RequestAttribute(Visitor.ID) String owner) { return store.runs(owner); }

    @PostMapping("/agent-runs")
    @ResponseStatus(ACCEPTED)
    Map<String, String> start(@RequestAttribute(Visitor.ID) String owner, @RequestBody RunInput input) {
        if (input.live() && !agent.available()) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "The live model is unavailable. Check the local model or the provider key.");
        String goal = input.live() ? required(input.goal(), 600, "Goal") : "Find a remote AI role for a Java backend engineer.";
        String resume = input.live() ? required(input.resume(), ResumeUpload.MAX_EVIDENCE_LENGTH, "Résumé") : Agent.SAMPLE_RESUME;
        String targetContext = input.live() ? optionalText(input.targetContext(), 4000, "Target job context") : "";
        String id = store.start(owner, goal, input.live() ? "LIVE" : "REPLAY", !"ollama".equals(agent.provider()));
        agent.queue(owner, id, goal, resume, input.live(), targetContext);
        return Map.of("id", id);
    }

    @GetMapping("/agent-runs/{id}")
    Map<String, Object> run(@RequestAttribute(Visitor.ID) String owner, @PathVariable String id) { return store.run(owner, id); }

    @DeleteMapping("/agent-runs/{id}")
    @ResponseStatus(NO_CONTENT)
    void deleteRun(@RequestAttribute(Visitor.ID) String owner, @PathVariable String id) {
        store.deleteRun(owner, id);
    }

    @PostMapping("/agent-runs/{id}/application")
    Map<String, Object> transition(@RequestAttribute(Visitor.ID) String owner, @PathVariable String id, @RequestBody ActionInput input) {
        store.transition(owner, id, required(input.action(), 20, "Action"));
        return store.run(owner, id);
    }

    @ExceptionHandler(ResponseStatusException.class)
    org.springframework.http.ResponseEntity<Map<String, String>> error(ResponseStatusException exception) {
        return org.springframework.http.ResponseEntity.status(exception.getStatusCode())
            .body(Map.of("message", exception.getReason() == null ? "Record unavailable." : exception.getReason()));
    }

    private String required(String value, int max, String label) {
        if (value == null || value.isBlank() || value.strip().length() > max) {
            throw new ResponseStatusException(BAD_REQUEST, label + " must contain 1–" + max + " characters.");
        }
        return value.strip();
    }

    private String optional(String value, int max) {
        if (value == null || value.isBlank()) return "";
        if (value.strip().length() > max) throw new ResponseStatusException(BAD_REQUEST, "A vacancy field is too long.");
        return value.strip();
    }

    private String optionalText(String value, int max, String label) {
        if (value == null || value.isBlank()) return "";
        if (value.strip().length() > max) throw new ResponseStatusException(BAD_REQUEST, label + " must contain no more than " + max + " characters.");
        return value.strip();
    }

    record ImportInput(String board, String company, String keyword) {}
    record JobInput(String title, String company, boolean remote, String description, String url) {}
    record RunInput(String goal, String resume, boolean live, String targetContext) {}
    record ActionInput(String action) {}
    record SavedVacancyInput(String url, String title, String company, String location,
                             String source, String experienceRange) {}
}
