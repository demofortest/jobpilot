const searchForm = document.querySelector('#vacancy-search');
const statusText = document.querySelector('#vacancy-status');
const results = document.querySelector('#vacancy-list');
const searchButton = searchForm.querySelector('button');
const fileInput = document.querySelector('#vacancy-resume');
const resumeStatus = document.querySelector('#resume-status');
const companyFilter = document.querySelector('#company-filter');
const companyControl = document.querySelector('#company-control');
const sortOrder = document.querySelector('#sort-order');
const sortControl = document.querySelector('#sort-control');
const pages = document.querySelector('#vacancy-pages');
const coveragePanel = document.querySelector('#vacancy-coverage');
const coverageSummary = document.querySelector('#vacancy-coverage-summary');
const coverageList = document.querySelector('#vacancy-coverage-list');
const sources = {
  GREENHOUSE: 'Greenhouse', LEVER: 'Lever', ASHBY: 'Ashby', WORKABLE: 'Workable',
  WE_WORK_REMOTELY: 'We Work Remotely', JOBICY: 'Jobicy', LINKEDIN: 'LinkedIn', NAUKRI: 'Naukri'
};
const publishers = {
  WE_WORK_REMOTELY: 'https://weworkremotely.com/',
  JOBICY: 'https://jobicy.com/',
  LINKEDIN: 'https://www.linkedin.com/jobs/',
  NAUKRI: 'https://www.naukri.com/'
};
const dna = document.querySelector('#career-dna');
const dnaSkills = document.querySelector('#dna-skills');
const dnaRoles = document.querySelector('#dna-roles');
const dnaIndustries = document.querySelector('#dna-industries');
const dnaEducation = document.querySelector('#dna-education');
const dnaCertifications = document.querySelector('#dna-certifications');
const dnaExperience = document.querySelector('#dna-experience');
const dnaEmpty = document.querySelector('#dna-empty');
const savedList = document.querySelector('#saved-list');
const savedCount = document.querySelector('#saved-count');
const savedStatus = document.querySelector('#saved-status');
let loaded = [];
let unavailable = [];
const saved = new Map();
let page = 0;
const PAGE_SIZE = 50;
let activeRequest;
let manualSearchVersion = 0;
let resumeProfileActive = false;

function element(tag, content, className) {
  const item = document.createElement(tag);
  item.textContent = content;
  if (className) item.className = className;
  return item;
}

function showChips(target, items, empty) {
  target.replaceChildren(...(items.length ? items : [empty]).map(item =>
    element('span', item, items.length ? 'match-chip' : 'muted')));
}

function showEvidence(target, items, empty) {
  target.replaceChildren(...(items.length ? items : [empty]).map(item => element('li', item)));
}

function citedDetails(title, excerpts, fallback) {
  const section = element('section', '', 'requirement');
  section.append(element('h3', title));
  if (!excerpts.length) {
    section.append(element('p', fallback, 'muted'));
  } else {
    const list = element('ul', '');
    excerpts.forEach(excerpt => list.append(element('li', excerpt)));
    section.append(list);
  }
  return section;
}

function jobFitExplanation(job) {
  const reasons = [];
  const skills = job.matchedSkills || [];
  if (skills.length) reasons.push('Skills from your search appear in the posting: ' + skills.join(', ') + '.');
  const years = searchForm.elements.years.value;
  if (years && job.experienceRange) reasons.push('Your ' + years + ' year experience filter is within the stated ' + job.experienceRange + ' range.');
  const role = searchForm.elements.role.value.trim();
  if (role) reasons.push('Your role preference (“' + role + '”) was used to rank the result.');
  const location = searchForm.elements.location.value.trim();
  if (location) reasons.push('The posting location matched your “' + location + '” filter.');
  const workMode = searchForm.elements.workMode.value;
  if (workMode) reasons.push('The posting matched your ' + ({remote: 'remote', hybrid: 'hybrid', onsite: 'on-site'}[workMode] || workMode) + ' work preference.');
  if (!reasons.length) return null;
  const detail = element('details', '', 'fit-explanation');
  detail.append(element('summary', resumeProfileActive ? 'Why this may fit your résumé' : 'Why this matches your search'));
  const list = element('ul', '');
  reasons.forEach(reason => list.append(element('li', reason)));
  detail.append(list);
  if (resumeProfileActive && skills.length) detail.append(element('p', 'Résumé keyword matches are evidence of mentions, not verified proficiency.', 'muted'));
  return detail;
}

function vacancyCard(job, explainFit = false) {
  const card = element('article', '', 'vacancy-card');
  const header = element('div', '', 'vacancy-heading');
  const heading = element('div', '');
  heading.append(element('p', job.company, 'vacancy-company'), element('h2', job.title));
  if (job.experienceRange) heading.append(element('p', 'Stated experience · ' + job.experienceRange, 'muted'));
  if (job.location) heading.append(element('p', job.location, 'muted'));
  const publisher = publishers[job.source];
  const sourceName = sources[job.source] || job.source;
  const licensed = job.source === 'LINKEDIN' || job.source === 'NAUKRI';
  const apply = element('a', licensed ? 'View listing ↗'
    : publisher ? 'View on ' + sourceName + ' ↗' : 'Apply on company portal ↗', 'button');
  apply.href = job.url;
  apply.target = '_blank';
  apply.rel = 'noopener noreferrer';
  apply.setAttribute('aria-label', (publisher ? 'View ' : 'Apply for ') + job.title + ' at ' + job.company + ' (new tab)');
  const actions = element('div', '', 'vacancy-actions');
  const save = element('button', saved.has(job.url) ? 'Saved' : 'Save job', 'quiet-button');
  save.type = 'button';
  save.setAttribute('aria-pressed', String(saved.has(job.url)));
  save.addEventListener('click', () => toggleSaved(job));
  actions.append(apply, save);
  if (explainFit) {
    const targetContext = JSON.stringify({
      title: job.title, company: job.company, location: job.location,
      experienceRange: job.experienceRange || '', experience: job.experience || [],
      skills: job.skills || [], source: job.source, applicationUrl: job.url,
    });
    const prepare = element('a', 'Prepare Me', 'quiet-button prepare-link');
    prepare.href = '/agent-studio.html?target=' + encodeURIComponent(targetContext);
    prepare.setAttribute('aria-label', 'Prepare with the AI Career Copilot for ' + job.title + ' at ' + job.company);
    actions.append(prepare);
  }
  header.append(heading, actions);
  const details = element('div', '', 'requirement-grid');
  details.append(
    citedDetails('Experience', job.experience || [], 'No years-of-experience figure found. See the full posting.'),
    citedDetails('Skills and qualifications', job.skills || [], 'See the full posting for skills and qualifications.')
  );
  card.append(header);
  if ((job.matchedSkills || []).length) {
    const matches = element('div', '', 'matched-skills');
    matches.append(element('span', 'Skills mentioned:', 'muted'));
    job.matchedSkills.forEach(skill => matches.append(element('span', skill, 'match-chip')));
    card.append(matches);
  }
  const explanation = explainFit ? jobFitExplanation(job) : null;
  if (explanation) card.append(explanation);
  const requirements = element('details', '');
  requirements.append(element('summary', 'View experience and skills'), details);
  card.append(requirements, element('p', 'Source: ' + sourceName, 'muted vacancy-source'));
  return card;
}

function renderCoverage(coverage, boardCount, unavailableBoards, unconfiguredSources) {
  coveragePanel.hidden = !coverage.length;
  coverageSummary.textContent = (boardCount - unavailableBoards.length) + ' of ' + boardCount + ' feeds checked';
  const entries = coverage.map(source => {
    const item = element('li', '');
    const label = sources[source.source] || source.source;
    const publisher = publishers[source.source];
    if (publisher) {
      const link = element('a', label);
      link.href = publisher;
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      item.append(link);
    } else {
      item.append(label);
    }
    item.append(' · ' + source.availableFeeds + '/' + source.feeds + ' available · ' + source.matches + ' matches');
    return item;
  });
  unconfiguredSources.forEach(source => {
    entries.push(element('li', (sources[source] || source) + ' · Authorized listing feed required'));
  });
  coverageList.replaceChildren(...entries);
}

async function toggleSaved(job) {
  const existing = saved.get(job.url);
  savedStatus.textContent = existing ? 'Removing saved job…' : 'Saving job…';
  try {
    const response = existing
      ? await fetch('/api/saved-vacancies/' + encodeURIComponent(existing.id), {method: 'DELETE'})
      : await fetch('/api/saved-vacancies', {method: 'POST', headers: {'Content-Type': 'application/json'}, body: JSON.stringify({
          url: job.url, title: job.title, company: job.company, location: job.location,
          source: job.source, experienceRange: job.experienceRange,
        })});
    if (!response.ok) throw new Error('Could not update saved jobs. Please try again.');
    if (existing) saved.delete(job.url);
    else saved.set(job.url, await response.json());
    savedStatus.textContent = existing ? 'Removed from saved jobs.' : 'Saved for this browser.';
    savedCount.textContent = saved.size ? '(' + saved.size + ')' : '';
    renderSaved();
    filterResults();
  } catch (error) {
    savedStatus.textContent = error.message;
  }
}

function renderSaved() {
  const jobs = [...saved.values()];
  savedCount.textContent = jobs.length ? '(' + jobs.length + ')' : '';
  savedList.replaceChildren(...(jobs.length
    ? jobs.map(job => vacancyCard(job))
    : [element('p', 'Saved roles will appear here. Save a job from the results below.', 'muted')]));
}

async function loadSaved() {
  try {
    const response = await fetch('/api/saved-vacancies');
    if (!response.ok) throw new Error();
    for (const job of await response.json()) saved.set(job.url, job);
    renderSaved();
  } catch {
    savedList.replaceChildren(element('p', 'Saved jobs could not be loaded. Refresh to try again.', 'muted'));
  }
}

function filterResults() {
  const company = companyFilter.value;
  let jobs = company ? loaded.filter(job => job.company === company) : [...loaded];
  if (sortOrder.value === 'company') jobs.sort((a, b) => a.company.localeCompare(b.company) || a.title.localeCompare(b.title));
  if (sortOrder.value === 'title') jobs.sort((a, b) => a.title.localeCompare(b.title) || a.company.localeCompare(b.company));
  const pageCount = Math.ceil(jobs.length / PAGE_SIZE);
  page = Math.min(page, Math.max(0, pageCount - 1));
  const start = page * PAGE_SIZE;
  results.replaceChildren(...jobs.slice(start, start + PAGE_SIZE).map(job => vacancyCard(job, true)));
  statusText.textContent = jobs.length
    ? (jobs.length > PAGE_SIZE ? 'Showing ' + (start + 1) + '–' + Math.min(start + PAGE_SIZE, jobs.length) + ' of ' + jobs.length + ' vacancies' + (company ? ' · ' + company : '') : (company ? jobs.length + ' of ' + loaded.length + ' vacancies · ' + company : 'All ' + jobs.length + ' matching vacancies'))
    : 'No vacancies matched these filters on the connected feeds.';
  pages.hidden = pageCount <= 1;
  pages.replaceChildren();
  if (pageCount > 1) {
    const previous = element('button', '← Previous', 'quiet-button');
    previous.type = 'button';
    previous.disabled = page === 0;
    previous.addEventListener('click', () => { page--; filterResults(); });
    const indicator = element('span', 'Page ' + (page + 1) + ' of ' + pageCount, 'muted');
    const next = element('button', 'Next →', 'quiet-button');
    next.type = 'button';
    next.disabled = page >= pageCount - 1;
    next.addEventListener('click', () => { page++; filterResults(); });
    pages.append(previous, indicator, next);
  }
  if (unavailable.length) statusText.textContent += ' Could not check ' + unavailable.join(', ') + '.';
}

function updateCompanies() {
  const counts = new Map();
  loaded.forEach(job => counts.set(job.company, (counts.get(job.company) || 0) + 1));
  const options = [...counts].sort(([left], [right]) => left.localeCompare(right));
  companyFilter.replaceChildren(new Option('All companies (' + loaded.length + ')', ''),
    ...options.map(([company, count]) => new Option(company + ' (' + count + ')', company)));
  companyControl.hidden = !loaded.length;
  sortControl.hidden = !loaded.length;
}

async function searchVacancies() {
  const fields = new FormData(searchForm);
  const role = fields.get('role').trim();
  const skills = fields.get('skills').trim();
  activeRequest?.abort();
  const request = new AbortController();
  activeRequest = request;
  const query = new URLSearchParams({role, skills, location: fields.get('location').trim(),
    workMode: fields.get('workMode'), allSkills: String(fields.has('allSkills')), allResults: 'true'});
  if (fields.get('years') !== '') query.set('years', fields.get('years'));
  searchButton.disabled = true;
  companyControl.hidden = true;
  coveragePanel.hidden = true;
  results.replaceChildren();
  results.setAttribute('aria-busy', 'true');
  statusText.textContent = 'Checking employer job feeds…';
  try {
    const response = await fetch('/api/vacancies?' + query, {signal: request.signal});
    if (!response.ok) throw new Error('Search could not finish. Check the filters and try again.');
    const {vacancies, unavailableBoards, boardCount, coverage = [], unconfiguredSources = []} = await response.json();
    if (request.signal.aborted) return;
    renderCoverage(coverage, boardCount, unavailableBoards, unconfiguredSources);
    if (unavailableBoards.length === boardCount) {
      statusText.textContent = 'The job feeds are temporarily unavailable. Try again shortly.';
      return;
    }
    loaded = vacancies;
    page = 0;
    unavailable = unavailableBoards;
    updateCompanies();
    filterResults();
  } catch (error) {
    if (!request.signal.aborted) statusText.textContent = error.message;
  } finally {
    if (activeRequest === request) {
      searchButton.disabled = false;
      results.setAttribute('aria-busy', 'false');
    }
  }
}

searchForm.addEventListener('submit', event => {
  event.preventDefault();
  manualSearchVersion++;
  searchVacancies();
});
companyFilter.addEventListener('change', () => { page = 0; filterResults(); });
sortOrder.addEventListener('change', () => { page = 0; filterResults(); });
searchForm.addEventListener('reset', () => {
  manualSearchVersion++;
  companyFilter.value = '';
  sortOrder.value = 'relevance';
  page = 0;
  queueMicrotask(searchVacancies);
});

fileInput.addEventListener('change', async () => {
  const file = fileInput.files[0];
  if (!file) return;
  const version = manualSearchVersion;
  fileInput.disabled = true;
  resumeStatus.textContent = 'Reading your résumé…';
  try {
    if (file.size > 2 * 1024 * 1024) throw new Error('Choose a file up to 2 MB.');
    const upload = new FormData();
    upload.append('file', file);
    const response = await fetch('/api/resume/extract?profile=true', {method: 'POST', body: upload});
    const profile = await response.json().catch(() => ({}));
    if (manualSearchVersion !== version) {
      resumeStatus.textContent = 'Your newer custom search is shown. Upload the résumé again to use it.';
      return;
    }
    if (!response.ok) throw new Error(profile.message || 'The résumé could not be read.');
    resumeProfileActive = true;
    searchForm.elements.skills.value = profile.skills.join(', ');
    searchForm.elements.role.value = '';
    searchForm.elements.years.value = profile.years ?? '';
    searchForm.elements.allSkills.checked = false;
    const detectedYears = profile.years == null ? 'No experience estimate' : profile.years + ' years detected';
    resumeStatus.textContent = profile.skills.length + ' skills detected. ' + detectedYears + '. '
      + (profile.skills.length ? 'Check or edit the filters below.' : 'Enter skills or a job title below to search.');
    dnaEmpty.hidden = true;
    showChips(dnaSkills, profile.skills, 'No known skills identified yet');
    showChips(dnaRoles, profile.roles || [], 'No clear role titles detected.');
    showChips(dnaIndustries, profile.industries || [], 'No clear industry signals detected.');
    showEvidence(dnaEducation, profile.education || [], 'No education text recognized.');
    showEvidence(dnaCertifications, profile.certifications || [], 'No certification text recognized.');
    dnaExperience.textContent = profile.years == null
      ? 'Experience is not clear from the document. Add your total years in the search filters to use it.'
      : profile.years + ' years of experience detected from résumé text. Review the editable search filter before searching.';
    if (profile.truncated) resumeStatus.textContent += ' Only the first 12,000 characters were analyzed.';
    if (profile.skills.length) await searchVacancies();
  } catch (error) {
    if (manualSearchVersion === version) resumeStatus.textContent = error.message;
  } finally {
    fileInput.value = '';
    fileInput.disabled = false;
  }
});

loadSaved();
