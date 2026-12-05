# JobPilot

JobPilot is a Java 21 and Spring Boot portfolio app for discovering roles in a job inbox, preparing evidence-based application drafts, and tracking outcomes. The dashboard includes a sample replay and a live agent mode.

## Run locally

Requires Java 21 and Maven.

```sh
mvn clean package
java -jar target/jobpilot-0.1.0.jar
```

Open [localhost:8080](http://localhost:8080). Click **Replay sample**, open its tool trace, approve the draft, and select **Simulate submission**. The sample uses fictional data and does not require a key. H2 stores local data under `data/`.

In Agent Studio, use **Upload résumé → Choose file** to extract text from a PDF or UTF-8 TXT file. Review and edit the extracted text in **Résumé evidence**. Uploading alone does not contact the model provider or save the original file.

For a live run, set `GROQ_API_KEY` in your shell before starting the app. Set `JOBPILOT_MODEL` to override the default `openai/gpt-oss-120b`. To call OpenAI directly, set `JOBPILOT_PROVIDER=openai` and `OPENAI_API_KEY`. The default for that provider is `gpt-5.4-mini`. OpenAI API calls may incur charges.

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

The demo uses an anonymous browser cookie to isolate imported jobs, runs, and applications. Use fictional data on public deployments. This version supports seed jobs and manually pasted postings. Scheduled company-board imports and account-based sign-in are future milestones.
