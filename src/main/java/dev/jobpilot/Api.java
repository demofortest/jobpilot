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

    Api(Store store, Agent agent) {
        this.store = store;
        this.agent = agent;
    }

    @GetMapping("/config")
    Map<String, Object> config() {
        return Map.of("liveAvailable", agent.available(), "sampleResume", Agent.SAMPLE_RESUME);
    }

    @GetMapping("/jobs")
    List<Map<String, Object>> jobs(@RequestAttribute(Visitor.ID) String owner) { return store.jobs(owner); }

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

    @GetMapping("/agent-runs")
    List<Map<String, Object>> runs(@RequestAttribute(Visitor.ID) String owner) { return store.runs(owner); }

    @PostMapping("/agent-runs")
    @ResponseStatus(ACCEPTED)
    Map<String, String> start(@RequestAttribute(Visitor.ID) String owner, @RequestBody RunInput input) {
        if (input.live() && !agent.available()) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Live runs require a provider key.");
        String goal = input.live() ? required(input.goal(), 600, "Goal") : "Find a remote AI role for a Java backend engineer.";
        String resume = input.live() ? required(input.resume(), 4200, "Résumé") : Agent.SAMPLE_RESUME;
        String id = store.start(owner, goal, input.live() ? "LIVE" : "REPLAY");
        agent.queue(owner, id, goal, resume, input.live());
        return Map.of("id", id);
    }

    @GetMapping("/agent-runs/{id}")
    Map<String, Object> run(@RequestAttribute(Visitor.ID) String owner, @PathVariable String id) { return store.run(owner, id); }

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

    record JobInput(String title, String company, boolean remote, String description, String url) {}
    record RunInput(String goal, String resume, boolean live) {}
    record ActionInput(String action) {}
}
