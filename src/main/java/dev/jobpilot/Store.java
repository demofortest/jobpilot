package dev.jobpilot;

import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Repository
class Store {
    private final JdbcTemplate db;

    Store(JdbcTemplate db) { this.db = db; }

    @PostConstruct
    void seed() {
        db.update("UPDATE runs SET status='FAILED',result='The app restarted before this run completed. Start a new run.' WHERE status IN ('QUEUED','RUNNING')");
        seed("demo-platform", "AI Platform Engineer", "Northstar Labs",
            "Build Spring Boot services integrating LLM APIs. Experience with Java, REST, and PostgreSQL required. Production LLM experience preferred.", true);
        seed("demo-research", "Machine Learning Research Engineer", "Aster Research",
            "Train foundation models using Python and PyTorch. Published ML research and GPU training experience required.", true);
        seed("demo-backend", "Backend Engineer", "Cedar Systems",
            "Design Java APIs and integrate PostgreSQL. This role is office based.", false);
    }

    private void seed(String id, String title, String company, String description, boolean remote) {
        db.update("""
            INSERT INTO jobs(id,title,company,remote,description)
            SELECT ?,?,?,?,? WHERE NOT EXISTS (SELECT 1 FROM jobs WHERE id=?)
            """, id, title, company, remote, description, id);
    }

    List<Map<String, Object>> jobs(String owner) {
        return db.queryForList("""
            SELECT j.id,j.title,j.company,j.remote,j.description,j.url,s.board,s.location,s.refreshed_at FROM jobs j
            LEFT JOIN job_sources s ON s.job_id=j.id
            WHERE j.owner IS NULL OR j.owner=? ORDER BY j.company,j.title LIMIT 100
            """, owner);
    }

    void addJob(String owner, String title, String company, boolean remote, String description, String url) {
        db.update("INSERT INTO jobs(id,owner,title,company,remote,description,url) VALUES (?,?,?,?,?,?,?)",
            UUID.randomUUID().toString(), owner, title, company, remote, description, url);
    }

    List<Map<String, Object>> savedVacancies(String owner) {
        return db.queryForList("""
            SELECT id,url,title,company,location,source,experience_range AS "experienceRange",saved_at AS "savedAt"
            FROM saved_vacancies WHERE owner=? ORDER BY saved_at DESC
            """, owner);
    }

    Map<String, Object> saveVacancy(String owner, String url, String title, String company, String location,
                                    String source, String experienceRange) {
        String id = UUID.nameUUIDFromBytes((owner + "/" + url).getBytes(StandardCharsets.UTF_8)).toString();
        int updated = db.update("""
            UPDATE saved_vacancies SET title=?,company=?,location=?,source=?,experience_range=?,saved_at=CURRENT_TIMESTAMP
            WHERE owner=? AND url=?
            """, title, company, location, source, experienceRange, owner, url);
        if (updated == 0) db.update("""
            INSERT INTO saved_vacancies(id,owner,url,title,company,location,source,experience_range)
            VALUES (?,?,?,?,?,?,?,?)
            """, id, owner, url, title, company, location, source, experienceRange);
        return db.queryForMap("""
            SELECT id,url,title,company,location,source,experience_range AS "experienceRange",saved_at AS "savedAt"
            FROM saved_vacancies WHERE id=? AND owner=?
            """, id, owner);
    }

    void deleteSavedVacancy(String owner, String id) {
        int removed = db.update("DELETE FROM saved_vacancies WHERE owner=? AND id=?", owner, id);
        if (removed == 0) throw new ResponseStatusException(NOT_FOUND, "Saved vacancy not found.");
    }

    record BoardJob(String externalId, String title, String location, String description, String url) {}

    @Transactional
    public synchronized void importBoard(String owner, String board, String company, List<BoardJob> jobs) {
        for (BoardJob job : jobs) {
            String id = UUID.nameUUIDFromBytes((owner + "/" + board + "/" + job.externalId()).getBytes(StandardCharsets.UTF_8)).toString();
            String title = bound(job.title(), 160);
            boolean remote = job.location().toLowerCase(Locale.ROOT).contains("remote");
            String description = bound(job.description(), 6500);
            int updated = db.update("UPDATE jobs SET title=?,company=?,remote=?,description=?,url=? WHERE id=?",
                title, company, remote, description, job.url(), id);
            if (updated == 0) {
                db.update("INSERT INTO jobs(id,owner,title,company,remote,description,url) VALUES (?,?,?,?,?,?,?)",
                    id, owner, title, company, remote, description, job.url());
                db.update("INSERT INTO job_sources(job_id,board,location) VALUES (?,?,?)", id, board, bound(job.location(), 500));
            } else {
                db.update("UPDATE job_sources SET location=?,refreshed_at=CURRENT_TIMESTAMP WHERE job_id=?",
                    bound(job.location(), 500), id);
            }
        }
    }

    private static String bound(String value, int max) {
        return value.substring(0, Math.min(value.length(), max));
    }

    Map<String, Object> job(String owner, String id) {
        return first(db.queryForList("""
            SELECT id,title,company,remote,description,url FROM jobs
            WHERE id=? AND (owner IS NULL OR owner=?)
            """, id, owner));
    }

    synchronized String start(String owner, String goal, String mode, boolean enforceQuota) {
        if (enforceQuota && "LIVE".equals(mode)) {
            Integer total = db.queryForObject("""
                SELECT COUNT(*) FROM runs WHERE mode='LIVE'
                AND created_at >= CURRENT_DATE
                """, Integer.class);
            Integer personal = db.queryForObject("""
                SELECT COUNT(*) FROM runs WHERE mode='LIVE' AND owner=?
                AND created_at >= CURRENT_DATE
                """, Integer.class, owner);
            if (total >= 10 || personal >= 2) throw new ResponseStatusException(TOO_MANY_REQUESTS, "Live run limit reached. Try the replay.");
        }
        String id = UUID.randomUUID().toString();
        db.update("INSERT INTO runs(id,owner,goal,mode,status) VALUES (?,?,?,?,'QUEUED')", id, owner, goal, mode);
        return id;
    }

    List<Map<String, Object>> runs(String owner) {
        return db.queryForList("""
            SELECT id,goal,mode,status,created_at FROM runs WHERE owner=?
            ORDER BY created_at DESC LIMIT 15
            """, owner);
    }

    Map<String, Object> run(String owner, String id) {
        Map<String, Object> run = first(db.queryForList("SELECT id,goal,mode,status,result FROM runs WHERE owner=? AND id=?", owner, id));
        run.put("events", db.queryForList("SELECT action,detail FROM run_events WHERE run_id=? ORDER BY id", id));
        List<Map<String, Object>> applications = db.queryForList("""
            SELECT a.status,a.draft,a.receipt,j.title,j.company,j.url FROM applications a
            JOIN jobs j ON j.id=a.job_id WHERE a.id=?
            """, id);
        if (!applications.isEmpty()) {
            Map<String, Object> application = applications.getFirst();
            application.put("timeline", db.queryForList("SELECT status,created_at FROM application_events WHERE application_id=? ORDER BY id", id));
            run.put("application", application);
        }
        return run;
    }

    void status(String id, String status, String result) {
        db.update("UPDATE runs SET status=?,result=? WHERE id=?", status, result, id);
    }

    void trace(String id, String action, String detail) {
        db.update("INSERT INTO run_events(run_id,action,detail) VALUES (?,?,?)", id, action, detail);
    }

    @Transactional
    public void complete(String id, String result, String jobId, String draft) {
        if (jobId != null) {
            db.update("INSERT INTO applications(id,job_id,draft,status) VALUES (?,?,?,'DRAFT_READY')", id, jobId, draft);
            applicationEvent(id, "DRAFT_READY");
        }
        status(id, "COMPLETE", result);
    }

    @Transactional
    public void deleteRun(String owner, String id) {
        Map<String, Object> run = first(db.queryForList("SELECT status FROM runs WHERE owner=? AND id=? FOR UPDATE", owner, id));
        if (List.of("QUEUED", "RUNNING").contains(run.get("status"))) {
            throw new ResponseStatusException(CONFLICT, "Wait for the run to finish before deleting it.");
        }
        db.update("DELETE FROM application_events WHERE application_id=?", id);
        db.update("DELETE FROM applications WHERE id=?", id);
        db.update("DELETE FROM run_events WHERE run_id=?", id);
        db.update("DELETE FROM runs WHERE id=?", id);
    }

    @Transactional
    public void transition(String owner, String id, String action) {
        first(db.queryForList("SELECT id FROM runs WHERE owner=? AND id=?", owner, id));
        Map<String, Object> application = first(db.queryForList("SELECT status,receipt FROM applications WHERE id=? FOR UPDATE", id));
        String current = (String) application.get("status");
        if ("simulate".equals(action) && application.get("receipt") != null) return;
        String target = switch (action) {
            case "approve" -> "DRAFT_READY".equals(current) ? "APPROVED" : null;
            case "simulate", "confirm" -> "APPROVED".equals(current) ? "APPLIED" : null;
            case "interview" -> "APPLIED".equals(current) ? "INTERVIEW" : null;
            case "offer" -> "INTERVIEW".equals(current) ? "OFFER" : null;
            case "reject" -> List.of("APPLIED", "INTERVIEW").contains(current) ? "REJECTED" : null;
            default -> null;
        };
        if (target == null) throw new ResponseStatusException(CONFLICT, "This action is unavailable in the current status.");
        String receipt = "simulate".equals(action) ? UUID.randomUUID().toString() : (String) application.get("receipt");
        db.update("UPDATE applications SET status=?,receipt=? WHERE id=?", target, receipt, id);
        applicationEvent(id, target);
    }

    private void applicationEvent(String id, String status) {
        db.update("INSERT INTO application_events(application_id,status) VALUES (?,?)", id, status);
    }

    private Map<String, Object> first(List<Map<String, Object>> rows) {
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        return rows.getFirst();
    }
}
