const jobs = document.querySelector('#job-list');
const runView = document.querySelector('#run-view');
const runs = document.querySelector('#run-list');
const agentForm = document.querySelector('#agent-form');
const live = document.querySelector('#live');
const replay = document.querySelector('#replay');
const heroReplay = document.querySelector('#hero-replay');
const search = document.querySelector('#job-search');
const remoteFilter = document.querySelector('#remote-filter');
let postings = [];
let currentEvidence;
let modelRetry;
const notice = document.querySelector('#notice');
const resumeFile = document.querySelector('#resume-file');
const uploadStatus = document.querySelector('#upload-status');
const goalInput = agentForm.elements.goal;
let liveAvailable = false;
let targetContext = '';
let targetResumeReady = false;
let sampleResumeText = '';
let requestVersion = 0;
let poll;
let latestRunId;

try {
  const target = new URLSearchParams(location.search).get('target');
  if (target && target.length <= 4000) {
    const parsed = JSON.parse(target);
    targetContext = JSON.stringify({
      title: String(parsed.title || '').slice(0, 160), company: String(parsed.company || '').slice(0, 100),
      location: String(parsed.location || '').slice(0, 500), experienceRange: String(parsed.experienceRange || '').slice(0, 100),
      experience: Array.isArray(parsed.experience) ? parsed.experience.map(String).slice(0, 3).map(value => value.slice(0, 280)) : [],
      skills: Array.isArray(parsed.skills) ? parsed.skills.map(String).slice(0, 5).map(value => value.slice(0, 280)) : [],
      source: String(parsed.source || '').slice(0, 24), applicationUrl: String(parsed.applicationUrl || '').slice(0, 2048),
    });
    if (parsed.title && parsed.company) {
      goalInput.value = 'Prepare me for ' + String(parsed.title).slice(0, 160) + ' at ' + String(parsed.company).slice(0, 100)
        + '. Compare my résumé with the selected posting, identify supported strengths and gaps, and make an interview preparation plan.';
      agentForm.elements.resume.value = '';
      uploadStatus.textContent = 'Selected posting context is ready. Upload your résumé or paste your own evidence before starting a live run.';
      targetResumeReady = false;
    } else targetContext = '';
  }
} catch { targetContext = ''; }

function updateLiveButton() {
  live.disabled = !liveAvailable || Boolean(targetContext && !targetResumeReady);
}

document.querySelectorAll('[data-mission]').forEach(button => {
  button.addEventListener('click', () => {
    goalInput.value = button.dataset.mission;
    goalInput.focus();
  });
});

function highlight(section) {
  document.querySelectorAll('nav a').forEach(link => {
    if (link.getAttribute('href') === section) link.setAttribute('aria-current', 'location');
    else link.removeAttribute('aria-current');
  });
}

function emptyRun() {
  runView.replaceChildren(node('p', 'Select a run or replay the sample to see its tool trace and draft here.', 'empty'));
}

function state(value) {
  const badge = node('span', label(value), 'state');
  badge.dataset.state = value;
  return badge;
}

async function api(path, body, method = body === undefined ? 'GET' : 'POST') {
  const options = body === undefined ? {method} : {
    method,
    headers: {'Content-Type': 'application/json'},
    body: JSON.stringify(body)
  };
  const response = await fetch('/api' + path, options);
  if (!response.ok) {
    const error = await response.json().catch(() => ({}));
    throw new Error(error.message || 'Request failed. Please try again.');
  }
  const text = await response.text();
  return text ? JSON.parse(text) : null;
}

function node(tag, text, className) {
  const element = document.createElement(tag);
  element.textContent = text;
  if (className) element.className = className;
  return element;
}

function report(error) { notice.textContent = error.message; }

async function loadJobs() {
  postings = await api('/jobs');
  document.querySelector('#job-count').textContent = postings.length;
  renderJobs();
  jobs.setAttribute('aria-busy', 'false');
}

function renderJobs() {
  const keyword = search.value.trim().toLowerCase();
  const items = postings.filter(job => (!remoteFilter.checked || job.remote)
    && [job.title, job.company, job.description].some(value => value.toLowerCase().includes(keyword)));
  jobs.replaceChildren(...items.map(job => {
    const card = node('article', '', 'job-card');
    const header = node('div', '', 'job-header');
    const initials = job.company.trim().split(/\s+/).slice(0, 2).map(word => word[0]).join('').toUpperCase();
    const mark = node('span', initials, 'job-mark');
    mark.setAttribute('aria-hidden', 'true');
    const title = node('div', '');
    title.append(node('h3', job.title), node('p', job.company + (job.remote ? ' · Remote' : ' · On-site'), 'muted'));
    header.append(mark, title);
    const details = node('details', '');
    details.append(node('summary', 'View posting'), node('p', job.description, 'draft'));
    if (job.url) {
      const link = node('a', 'Open employer posting ↗', 'job-link');
      link.href = job.url;
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      details.append(link);
    }
    const source = job.board ? 'Greenhouse · ' + new Date(job.refreshed_at).toLocaleDateString()
      : job.id.startsWith('demo-') ? 'Fictional sample' : 'Manually added';
    card.append(header, node('p', source + (job.location ? ' · ' + job.location : ''), 'muted job-meta'), details);
    return card;
  }));
  if (!items.length) jobs.append(node('p', 'No jobs match these filters.', 'empty'));
}

async function loadRuns(selected = '') {
  const items = await api('/agent-runs');
  runs.replaceChildren(new Option('Select a run', ''), ...items.map(run =>
    new Option(run.mode + ' · ' + run.goal, run.id)
  ));
  runs.value = selected;
  latestRunId = items[0]?.id;
  document.querySelector('#run-count').textContent = items.length;
  document.querySelector('#latest-status').textContent = items[0] ? label(items[0].status) : 'No runs yet';
}

function label(value) { return value.toLowerCase().replaceAll('_', ' '); }

function appendCitedEvidence(container, text, excerpts) {
  if (!text || !excerpts.length) return;
  const numbers = new Set([...text.matchAll(/\[E(\d+)\]/g)].map(match => Number(match[1])));
  const references = [...numbers].filter(number => excerpts[number - 1]);
  if (!references.length) return;
  const evidence = node('details', '');
  evidence.append(node('summary', 'Review cited résumé excerpts'));
  for (const number of references) evidence.append(node('p', '[E' + number + '] ' + excerpts[number - 1], 'muted'));
  container.append(evidence);
}

function renderRun(run) {
  if (run.id === latestRunId) document.querySelector('#latest-status').textContent = label(run.status);

  const summary = node('div', '', 'run-summary');
  const header = node('div', '', 'run-header');
  header.append(node('h3', run.mode === 'LIVE' ? 'Live model run' : 'Simulated sample'), state(run.status));
  summary.append(header);
  const liveExcerpts = currentEvidence?.id === run.id ? currentEvidence.excerpts : [];
  if (run.result) {
    summary.append(node('p', run.result, 'muted draft'));
    if (!run.application) appendCitedEvidence(summary, run.result, liveExcerpts);
  }
  if (!['QUEUED', 'RUNNING'].includes(run.status)) {
    const remove = node('button', 'Delete run', 'secondary');
    remove.type = 'button';
    remove.addEventListener('click', async () => {
      if (!window.confirm('Delete this run, its tool history, and its application?')) return;
      try {
        await api('/agent-runs/' + run.id, undefined, 'DELETE');
        if (currentEvidence?.id === run.id) currentEvidence = undefined;
        await loadRuns();
        await openRun('');
        notice.textContent = 'Run deleted.';
      } catch (error) { report(error); }
    });
    summary.append(remove);
  }
  runView.replaceChildren(summary);

  if (run.events.length) {
    const list = node('ol', '', 'trace');
    run.events.forEach(event => {
      const item = node('li', '');
      item.append(node('strong', event.action), document.createTextNode(event.detail));
      list.append(item);
    });
    runView.append(node('h3', 'Tool trace'), list);
  }

  const application = run.application;
  if (!application) return;
  const card = node('div', '', 'application-card');
  const applicationHeader = node('div', '', 'run-header');
  const statusBadge = state(application.status);
  if (application.receipt) statusBadge.textContent = application.status === 'APPLIED'
    ? 'Simulated submission' : 'Simulated · ' + label(application.status);
  applicationHeader.append(node('h3', application.title + ' · ' + application.company), statusBadge);
  card.append(applicationHeader, node('p', application.draft, 'draft'));
  const excerpts = run.mode === 'REPLAY' ? [
    'Built Spring Boot REST APIs backed by PostgreSQL.',
    'Designed retry-safe workflows for internal services.'
  ] : liveExcerpts;
  appendCitedEvidence(card, application.draft, excerpts);
  if (application.receipt) card.append(node('p', 'Simulated receipt · ' + application.receipt, 'muted'));
  runView.append(card);

  const actionGroup = node('div', '', 'actions');
  const actions = {
    DRAFT_READY: [['approve', 'Approve draft']],
    APPROVED: [['simulate', 'Simulate submission'], ['confirm', 'Confirm real submission']],
    APPLIED: [['interview', 'Record interview'], ['reject', 'Record rejection']],
    INTERVIEW: [['offer', 'Record offer'], ['reject', 'Record rejection']]
  };
  for (const [action, caption] of actions[application.status] || []) {
    const button = node('button', caption);
    button.type = 'button';
    button.addEventListener('click', async () => {
      notice.textContent = '';
      button.disabled = true;
      try {
        const updated = await api('/agent-runs/' + run.id + '/application', {action});
        if (runs.value === run.id) renderRun(updated);
      } catch (error) {
        report(error);
      } finally {
        button.disabled = false;
      }
    });
    if (action === 'simulate' || application.url || action !== 'confirm') actionGroup.append(button);
  }
  if (application.status === 'APPROVED' && application.url) {
    const link = node('a', 'Open employer form');
    link.href = application.url;
    link.target = '_blank';
    link.rel = 'noopener noreferrer';
    actionGroup.prepend(link);
  }
  if (actionGroup.childElementCount) card.append(actionGroup);
  const timeline = node('ol', '', 'timeline');
  application.timeline.forEach(event => timeline.append(node('li',
    application.receipt && event.status === 'APPLIED' ? 'Simulated submission' : label(event.status))));
  runView.append(node('h3', 'Application timeline'), timeline);
}

async function openRun(id, version = ++requestVersion) {
  clearTimeout(poll);
  if (!id) {
    emptyRun();
    return;
  }
  const result = await api('/agent-runs/' + id);
  if (version !== requestVersion) return;
  renderRun(result);
  if (['QUEUED', 'RUNNING'].includes(result.status)) {
    poll = setTimeout(() => openRun(id, version).catch(report), 1000);
  }
}

async function startRun(isLive) {
  if (isLive && targetContext && !targetResumeReady) {
    notice.textContent = 'Upload your résumé or paste your own evidence before starting this target-job mission.';
    return;
  }
  notice.textContent = '';
  live.disabled = replay.disabled = heroReplay.disabled = true;
  try {
    const fields = new FormData(agentForm);
    const input = isLive ? {live: true, goal: fields.get('goal'), resume: fields.get('resume'), targetContext} : {live: false};
    const {id} = await api('/agent-runs', input);
    if (isLive) currentEvidence = {id, excerpts: input.resume.split(/\r\n|[\n\r\u0085\u2028\u2029]|(?<=[.!?])\s+/).map(line => line.trim()).filter(Boolean)};
    await loadRuns(id);
    await openRun(id);
    highlight('#tracker');
    document.querySelector('#tracker').scrollIntoView({block: 'start'});
  } catch (error) {
    report(error);
  } finally {
    updateLiveButton();
    replay.disabled = heroReplay.disabled = false;
  }
}

document.querySelector('#job-form').addEventListener('submit', async event => {
  event.preventDefault();
  notice.textContent = '';
  const form = event.currentTarget;
  const fields = new FormData(form);
  try {
    await api('/jobs', {...Object.fromEntries(fields), remote: fields.has('remote')});
    form.reset();
    await loadJobs();
    notice.textContent = 'Posting added.';
  } catch (error) { report(error); }
});

resumeFile.addEventListener('change', async () => {
  const file = resumeFile.files[0];
  if (!file) return;
  resumeFile.disabled = true;
  uploadStatus.removeAttribute('data-error');
  uploadStatus.textContent = 'Extracting résumé text…';
  try {
    if (file.size > 2 * 1024 * 1024) throw new Error('Choose a file up to 2 MB.');
    const form = new FormData();
    form.append('file', file);
    const response = await fetch('/api/resume/extract', {method: 'POST', body: form});
    const result = await response.json().catch(() => ({}));
    if (!response.ok) throw new Error(result.message || 'The résumé could not be read.');
    agentForm.elements.resume.value = result.text;
    if (targetContext) {
      targetResumeReady = Boolean(result.text.trim());
      updateLiveButton();
    }
    uploadStatus.textContent = result.truncated
      ? 'The first 12,000 characters were added. Edit the evidence below to include the details you want to use.'
      : file.name + ' added. Review the extracted evidence below.';
  } catch (error) {
    uploadStatus.setAttribute('data-error', '');
    uploadStatus.textContent = error.message;
  } finally {
    resumeFile.value = '';
    resumeFile.disabled = false;
  }
});

agentForm.addEventListener('submit', event => { event.preventDefault(); startRun(true); });
agentForm.elements.resume.addEventListener('input', () => {
  if (!targetContext) return;
  targetResumeReady = Boolean(agentForm.elements.resume.value.trim())
    && agentForm.elements.resume.value.trim() !== sampleResumeText;
  updateLiveButton();
});
replay.addEventListener('click', () => startRun(false));
heroReplay.addEventListener('click', () => startRun(false));
search.addEventListener('input', renderJobs);
remoteFilter.addEventListener('change', renderJobs);
document.querySelector('#board-form').addEventListener('submit', async event => {
  event.preventDefault();
  const form = event.currentTarget;
  const button = form.querySelector('button');
  button.disabled = true;
  notice.textContent = 'Importing Greenhouse postings…';
  try {
    const result = await api('/jobs/import', Object.fromEntries(new FormData(form)));
    await loadJobs();
    notice.textContent = result.imported + ' matching postings refreshed.';
  } catch (error) { report(error); }
  finally { button.disabled = false; }
});
runs.addEventListener('change', () => openRun(runs.value).catch(report));

async function initialize() {
  await loadJobs();
  await loadRuns();
  await loadModelConfig();
}

async function loadModelConfig() {
  const config = await api('/config');
  liveAvailable = config.liveAvailable;
  sampleResumeText = config.sampleResume;
  if (!targetContext && !agentForm.elements.resume.value) agentForm.elements.resume.value = config.sampleResume;
  updateLiveButton();
  document.querySelector('#provider-status').textContent = liveAvailable ? (config.provider === 'ollama' ? 'Local live model' : 'Live model configured') : 'Sample mode';
  document.querySelector('#agent-hint').textContent = targetContext
    ? (config.provider === 'ollama' ? 'The selected employer posting is supplied as the mission context. Upload only the résumé evidence you want Ollama to read.' : 'The selected employer posting and the résumé evidence you enter are sent to the configured model provider only when you start a live run.')
    : liveAvailable
    ? (config.provider === 'ollama' ? 'Live runs use Ollama on this computer.' : 'Live runs send relevant job and résumé text to the model provider.')
    : config.provider === 'ollama' ? 'Waiting for the local model. The fictional replay is available now.'
    : 'Live runs need a configured model. The fictional replay ignores these fields.';
  clearTimeout(modelRetry);
  if (config.provider === 'ollama' && !liveAvailable) {
    modelRetry = setTimeout(() => loadModelConfig().catch(report), 8000);
  }
}
window.addEventListener('hashchange', () => highlight(location.hash || '#overview'));
highlight(location.hash || '#overview');
initialize().catch(report);
