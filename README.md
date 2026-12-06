# JobPilot

JobPilot is a Java 21 and Spring Boot portfolio app for discovering roles in a job inbox, preparing evidence-based application drafts, and tracking outcomes. The dashboard includes a sample replay and a live agent mode.

## Run locally

Requires Java 21 and Maven.

```sh
mvn clean package
java -jar target/jobpilot-0.1.0.jar
```

Open [localhost:8080](http://localhost:8080) and search by job title, comma-separated skills, location, experience, or work arrangement. Every field is optional. A supplied title ranks skill matches even when the title differs. Results use pages of 50 and remove duplicate posting URLs while keeping distinct job IDs. Experience ranges are inclusive. If you enter years, postings without a parsed matching requirement are excluded. Enter `India or worldwide` to include jobs in India and remote openings advertised worldwide.

Vacancy Finder combines public company feeds on Greenhouse, Lever, Ashby, and Workable with [We Work Remotely](https://weworkremotely.com/remote-job-rss-feed) and [Jobicy](https://jobicy.com/jobs-rss-feed). The source summary shows available feeds and matching vacancies for each provider. Employer feeds use direct application links where offered. Remote publisher results link to the original publisher's listing. Jobicy supplies recent openings for India and worldwide and is refreshed at most once per hour.

### LinkedIn and Naukri listing access

With permission to display a partner's listings, configure an HTTPS endpoint that returns one complete JSON snapshot. Set `JOBPILOT_LINKEDIN_FEED_URL` or `JOBPILOT_NAUKRI_FEED_URL` on the server. For a feed protected by a bearer token, set `JOBPILOT_LINKEDIN_FEED_TOKEN` or `JOBPILOT_NAUKRI_FEED_TOKEN` as a secret. Use a snapshot endpoint provided by the authorized distributor or an adapter that translates its licensed API to this format.

```json
{
  "jobs": [
    {
      "title": "Example Backend Engineer",
      "company": "Example Employer",
      "location": "Bengaluru, India",
      "remote": true,
      "url": "https://example.com/jobs/backend",
      "description": "3–5 years of professional experience with Java and Spring Boot.",
      "active": true,
      "expiresAt": "2027-01-01T00:00:00Z"
    }
  ]
}
```

`title`, `company`, and `url` are required. The other fields are optional. Use plain text for `description` and an ISO timestamp for `expiresAt`. The snapshot must reflect openings the provider currently makes available. JobPilot skips inactive and expired listings, caches successful snapshots for five minutes, and applies the same skills, location, and experience filters as it does to employer feeds. The search summary distinguishes sources awaiting access from configured feeds that failed to respond. LinkedIn’s Job Posting API and Naukri’s recruiter integrations publish jobs to those platforms. This connector requires separate listing access.

Upload a PDF or TXT in the vacancy finder to extract recognized skills, title signals, industry signals, education/certification excerpts and an experience estimate locally. Review the Career DNA snapshot and edit the search filters before using them. The vacancy-search upload does not save the file or send résumé text to an AI provider. Job cards show posting-derived experience and skills excerpts, explain which entered filters matched, link directly to the employer application page, and can be saved. The explanation uses observed text matches; it does not claim a proficiency level or invent a match percentage. **Prepare Me** opens Agent Studio with the selected posting's public requirements. For that targeted mission, the sample résumé is cleared and a live run stays disabled until the user uploads or pastes their own résumé evidence. Saved jobs use the existing visitor cookie and database, and are isolated by browser. Search requires no model key. The [Agent Studio](http://localhost:8080/agent-studio.html) remains a separate, optional route, with one-click mission prompts, sample replay and a bounded live tool-calling run. It records actual tool calls, surfaces candidate evidence, and supports reviewable draft approval and simulated application tracking. The sample uses fictional data and does not require a key. H2 stores local data under `data/`.

Career Boost is an optional floating panel available on the search and Agent Studio pages. It loads the official YouTube IFrame Player API only after the user opens the panel and selects **Enable YouTube player**. Ten listed videos link to official music-label channels. The video player remains visible with YouTube controls and branding; playback must be started by the user. JobPilot does not download, store, or proxy audio. If a video cannot embed, use the direct YouTube link in the panel.

In Agent Studio, use **Upload résumé → Choose file** to extract text from a PDF or UTF-8 TXT file. Review and edit the extracted text in **Résumé evidence**. Uploading alone does not contact the model provider or save the original file.

For a local live run, start Ollama and pull `qwen3:1.7b`. Set `JOBPILOT_PROVIDER=ollama`; use `JOBPILOT_OLLAMA_PORT` if Ollama is listening on a different loopback port. For Groq, set `GROQ_API_KEY` in your shell before starting the app. Set `JOBPILOT_MODEL` to override the default `openai/gpt-oss-120b`. To call OpenAI directly, set `JOBPILOT_PROVIDER=openai` and `OPENAI_API_KEY`. The default for that provider is `gpt-5.4-mini`. OpenAI API calls may incur charges.

## Architecture

```text
Browser ──HTTP── Spring Boot API ──JDBC── PostgreSQL or local H2
                        │
                  Background worker ──HTTPS── Groq or OpenAI
                        │
           Validated Java tools ── job search, posting lookup, résumé excerpts
```

The worker sends a goal and tool definitions to the model. The model requests one or more tools. Java runs the allowed tools, records their results, and adds those results to the next model request. The final response includes a summary and may include a draft with evidence IDs. The app checks that each declared citation exists and that the job was inspected. You still review the wording before approving.

This MVP uses the JDK HTTP client for an explicit tool-calling loop over the OpenAI-compatible chat endpoint. Each run has a turn limit, a tool-call limit, and request timeouts. Live runs are limited to two per browser and ten total per database day on the intended single-instance deployment.

Draft approval, manual confirmation, and simulated submission are separate API actions. Simulated submission saves a single receipt in the same database transaction as the status change. An application can then advance to interview, offer, or rejection. Real submission is manual through the posting's employer link.

## Deploy the free demo

1. Put this directory at the root of a Git repository and connect it to Render as a Docker web service using the Free plan.
2. Create a Neon PostgreSQL database on the Free plan. Supply the JDBC URL, user, and password to Render as `DATABASE_URL`, `DATABASE_USER`, and `DATABASE_PASSWORD`. The URL takes the form `jdbc:postgresql://HOST/DB?sslmode=require`.
3. Add `GROQ_API_KEY` as a Render secret to enable live runs. Start with replay mode if you prefer to keep live runs disabled.
4. Set `JOBPILOT_SECURE_COOKIE=true` for the HTTPS deployment. The included `render.yaml` configures the Free service and prompts for the three database settings. Add the optional Groq key in Render’s Environment settings to enable live runs.
5. Verify the public URL, a replay, and a live run if a key is configured. Render and the model provider have free-tier limits.

The demo uses an anonymous browser cookie to isolate imported jobs, runs, and applications. Use fictional data on public deployments. This version supports sample jobs, manually pasted postings, and on-demand imports from a Greenhouse board. Scheduled company-board imports and account-based sign-in are future milestones.
