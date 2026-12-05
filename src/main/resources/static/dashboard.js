const jobs = document.querySelector('#job-list');
const runView = document.querySelector('#run-view');
const runs = document.querySelector('#run-list');
const agentForm = document.querySelector('#agent-form');
const live = document.querySelector('#live');
const replay = document.querySelector('#replay');
const notice = document.querySelector('#notice');
const resumeFile = document.querySelector('#resume-file');
const uploadStatus = document.querySelector('#upload-status');
let liveAvailable = false;
let requestVersion = 0;
let poll;
let latestRunId;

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

async function api(path, body) {
  const options = body === undefined ? {} : {
    method: 'POST',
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
  const items = await api('/jobs');
  document.querySelector('#job-count').textContent = items.length;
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
    card.append(header, details);
    return card;
  }));
  jobs.setAttribute('aria-busy', 'false');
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

function renderRun(run) {
  if (run.id === latestRunId) document.querySelector('#latest-status').textContent = label(run.status);

  const summary = node('div', '', 'run-summary');
  const header = node('div', '', 'run-header');
  header.append(node('h3', run.mode === 'LIVE' ? 'Live model run' : 'Simulated sample'), state(run.status));
  summary.append(header);
  if (run.result) summary.append(node('p', run.result, 'muted'));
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
  applicationHeader.append(node('h3', application.title + ' · ' + application.company), state(application.status));
  card.append(applicationHeader, node('p', application.draft, 'draft'));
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
  application.timeline.forEach(event => timeline.append(node('li', label(event.status))));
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
  notice.textContent = '';
  live.disabled = replay.disabled = true;
  try {
    const fields = new FormData(agentForm);
    const {id} = await api('/agent-runs', {live: isLive, goal: fields.get('goal'), resume: fields.get('resume')});
    await loadRuns(id);
    await openRun(id);
    highlight('#tracker');
    document.querySelector('#tracker').scrollIntoView({block: 'start'});
  } catch (error) {
    report(error);
  } finally {
    live.disabled = !liveAvailable;
    replay.disabled = false;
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
    uploadStatus.textContent = result.truncated
      ? 'The first 4,200 characters were added. Edit the evidence below to include the details you want to use.'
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
replay.addEventListener('click', () => startRun(false));
runs.addEventListener('change', () => openRun(runs.value).catch(report));

async function initialize() {
  await loadJobs();
  await loadRuns();
  const config = await api('/config');
  liveAvailable = config.liveAvailable;
  live.disabled = !liveAvailable;
  if (!agentForm.elements.resume.value) agentForm.elements.resume.value = config.sampleResume;
  document.querySelector('#provider-status').textContent = liveAvailable ? 'Live model connected' : 'Sample mode';
  document.querySelector('#agent-hint').textContent = liveAvailable
    ? 'Live runs send relevant job and résumé text to the model provider.'
    : 'Sample runs use fictional data and require no API key.';
}
window.addEventListener('hashchange', () => highlight(location.hash || '#overview'));
highlight(location.hash || '#overview');
initialize().catch(report);
