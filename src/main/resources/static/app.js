'use strict';

const API = '/api/v1';
const TOKEN_KEY = 'harolaunch-token';

const state = {
  token: sessionStorage.getItem(TOKEN_KEY),
  user: null,
  projects: [],
  signingUp: false,
};

// ---------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------

const $ = (id) => document.getElementById(id);

function esc(value) {
  return String(value ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

function icon(name, size = '') {
  return `<svg class="icon ${size}"><use href="#i-${name}"/></svg>`;
}

function timeAgo(iso) {
  const seconds = Math.round((Date.now() - new Date(iso).getTime()) / 1000);
  if (seconds < 60) return 'just now';
  const units = [['year', 31536000], ['month', 2592000], ['day', 86400], ['hour', 3600], ['minute', 60]];
  for (const [unit, size] of units) {
    const n = Math.floor(seconds / size);
    if (n >= 1) return `${n} ${unit}${n > 1 ? 's' : ''} ago`;
  }
  return 'just now';
}

function shortUrl(url) {
  return String(url || '').replace(/^https?:\/\//, '').replace(/\/$/, '');
}

function repoName(url) {
  return shortUrl(url).replace(/^github\.com\//, '');
}

// Project identity: a stable color per project, initials and language colors.
function hue(text) {
  let h = 0;
  for (const ch of String(text)) h = (h * 31 + ch.charCodeAt(0)) % 360;
  return h;
}

function initials(name) {
  const words = String(name).replace(/[-_.]/g, ' ').split(/\s+/).filter(Boolean);
  return (words.length > 1 ? words[0][0] + words[1][0] : String(name).slice(0, 2)).toUpperCase();
}

function tile(project, size = '') {
  return `<span class="tile ${size}" style="--h:${hue(project.name)}">${esc(initials(project.name))}</span>`;
}

const LANGUAGE_COLORS = {
  java: '#b07219', javascript: '#f1e05a', typescript: '#3178c6', python: '#3572A5', html: '#e34c26',
  css: '#663399', go: '#00ADD8', kotlin: '#A97BFF', php: '#4F5D95', ruby: '#701516', rust: '#dea584',
  'c#': '#178600', dart: '#00B4AB', swift: '#F05138',
};

function language(project) {
  const name = project.analysis?.language || 'Unknown';
  const color = LANGUAGE_COLORS[name.split('/')[0].trim().toLowerCase()];
  return `<span class="lang" style="--lc:${color || 'var(--text-3)'}">${esc(name.split('/')[0])}</span>`;
}

// The four stages a project moves through.
// Every project travels the same four stops.
const STAGES = [
  { label: 'Upload', done: () => true },
  { label: 'GitHub', done: (p) => !!p.repositoryUrl },
  { label: 'Live', done: (p) => !!p.deploymentUrl },
  { label: 'Portfolio', done: (p) => !!p.portfolioPublic },
];

function currentStop(project) {
  return STAGES.findIndex((s) => !s.done(project));
}

function stopClass(project, i) {
  if (STAGES[i].done(project)) return i === 2 ? 'done live' : 'done';
  return i === currentStop(project) ? 'current' : '';
}

function miniRoute(project) {
  const next = currentStop(project);
  const caption = next === -1 ? 'All four stops done' : `Next stop: <b>${STAGES[next].label}</b>`;
  return `<ol class="route mini" aria-label="${next === -1 ? 'Complete' : 'Next stop ' + STAGES[next].label}">${STAGES.map((_, i) =>
    `<li class="stop ${stopClass(project, i)}"><span class="station"></span></li>`).join('')}</ol>
    <div class="route-caption">${caption}</div>`;
}

// A scaled-down, non-interactive view of a deployed site inside a browser frame.
function browserPreview(url) {
  return `<div class="browser">
    <div class="browser-bar"><span></span><span></span><span></span><div class="browser-url">${icon('lock')}${esc(shortUrl(url))}</div></div>
    <div class="browser-view"><iframe src="${esc(url)}" sandbox="allow-scripts" loading="lazy" tabindex="-1" referrerpolicy="no-referrer" title="Preview of ${esc(shortUrl(url))}"></iframe></div>
  </div>`;
}

function fitPreviews() {
  document.querySelectorAll('.browser-view').forEach((view) => {
    const frame = view.querySelector('iframe');
    if (frame) frame.style.transform = `scale(${view.clientWidth / 1280})`;
  });
}
window.addEventListener('resize', fitPreviews);

let toastTimer;
function toast(message, isError = false) {
  const el = $('toast');
  el.textContent = message;
  el.className = 'toast' + (isError ? ' error' : '');
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => el.classList.add('hidden'), 4500);
}

async function api(path, options = {}) {
  const headers = { ...(options.headers || {}) };
  if (state.token) headers.Authorization = 'Bearer ' + state.token;
  if (options.body && !(options.body instanceof FormData)) headers['Content-Type'] = 'application/json';

  const response = await fetch(API + path, { ...options, headers });
  if (response.status === 401) {
    signOut();
    throw new Error('Your session has expired. Please sign in again.');
  }
  const data = response.status === 204 ? null : await response.json().catch(() => null);
  if (!response.ok) throw new Error(data?.detail || 'Something went wrong. Please try again.');
  return data;
}

// Minimal Markdown renderer for README previews. Input is escaped first.
function renderMarkdown(source) {
  const inline = (text) => text
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>')
    .replace(/\[([^\]]+)\]\((https:\/\/[^)\s]+)\)/g, '<a href="$2" target="_blank" rel="noopener">$1</a>');

  const lines = esc(source).split('\n');
  const html = [];
  let i = 0;
  while (i < lines.length) {
    const line = lines[i];
    if (line.startsWith('```')) {
      const code = [];
      i++;
      while (i < lines.length && !lines[i].startsWith('```')) code.push(lines[i++]);
      html.push(`<pre><code>${code.join('\n')}</code></pre>`);
      i++;
    } else if (/^#{1,3} /.test(line)) {
      const level = line.match(/^#+/)[0].length;
      html.push(`<h${level}>${inline(line.slice(level + 1))}</h${level}>`);
      i++;
    } else if (/^\s*[-*] /.test(line)) {
      const items = [];
      while (i < lines.length && /^\s*[-*] /.test(lines[i])) items.push(`<li>${inline(lines[i++].replace(/^\s*[-*] /, ''))}</li>`);
      html.push(`<ul>${items.join('')}</ul>`);
    } else if (line.startsWith('|')) {
      const rows = [];
      while (i < lines.length && lines[i].startsWith('|')) {
        const cells = lines[i++].split('|').slice(1, -1).map((c) => c.trim());
        if (cells.every((c) => /^-+$/.test(c))) continue;
        rows.push(`<tr>${cells.map((c) => `<td>${inline(c)}</td>`).join('')}</tr>`);
      }
      html.push(`<table>${rows.join('')}</table>`);
    } else if (/^-{3,}$/.test(line.trim())) {
      html.push('<hr>');
      i++;
    } else if (line.trim()) {
      const para = [];
      while (i < lines.length && lines[i].trim() && !/^(#|```|\||\s*[-*] )/.test(lines[i])) para.push(lines[i++]);
      html.push(`<p>${inline(para.join(' '))}</p>`);
    } else {
      i++;
    }
  }
  return html.join('\n');
}

// ---------------------------------------------------------------------------
// Authentication
// ---------------------------------------------------------------------------

function showSignIn() {
  $('app').classList.add('hidden');
  $('authScreen').classList.remove('hidden');
}

function signOut() {
  state.token = null;
  state.user = null;
  sessionStorage.removeItem(TOKEN_KEY);
  showSignIn();
}

function setAuthMode(signingUp) {
  state.signingUp = signingUp;
  $('authTitle').textContent = signingUp ? 'Create your account' : 'Sign in';
  $('authSubtitle').textContent = signingUp ? 'You will need a GitHub account when you publish, not now.' : 'Welcome back.';
  $('authSubmit').textContent = signingUp ? 'Create account' : 'Sign in';
  $('switchText').textContent = signingUp ? 'Already have an account?' : 'New here?';
  $('authToggle').textContent = signingUp ? 'Sign in' : 'Create an account';
  $('nameField').classList.toggle('hidden', !signingUp);
  $('passwordHint').classList.toggle('hidden', !signingUp);
  $('password').autocomplete = signingUp ? 'new-password' : 'current-password';
  $('authError').textContent = '';
}

$('authToggle').addEventListener('click', () => setAuthMode(!state.signingUp));

$('authForm').addEventListener('submit', async (event) => {
  event.preventDefault();
  const button = $('authSubmit');
  const body = { email: $('email').value.trim(), password: $('password').value };
  if (state.signingUp) body.displayName = $('displayName').value.trim();
  $('authError').textContent = '';
  button.disabled = true;
  try {
    const result = await api('/auth/' + (state.signingUp ? 'register' : 'login'), { method: 'POST', body: JSON.stringify(body) });
    state.token = result.accessToken;
    sessionStorage.setItem(TOKEN_KEY, state.token);
    await start();
  } catch (error) {
    $('authError').textContent = error.message;
  } finally {
    button.disabled = false;
  }
});

$('logout').addEventListener('click', signOut);

async function start() {
  if (!state.token) return showSignIn();
  try {
    state.user = await api('/auth/me');
  } catch (error) {
    return showSignIn();
  }
  $('authScreen').classList.add('hidden');
  $('app').classList.remove('hidden');
  $('accountName').textContent = state.user.displayName;
  $('accountEmail').textContent = state.user.email;
  $('avatar').textContent = initials(state.user.displayName);
  $('avatar').title = `${state.user.displayName} (${state.user.email})`;
  $('portfolioLink').href = '/u/' + encodeURIComponent(state.user.profileSlug);
  await loadProjects();
  route();
}

async function loadProjects() {
  try {
    state.projects = await api('/projects');
  } catch (error) {
    toast(error.message, true);
  }
}

// ---------------------------------------------------------------------------
// Routing
// ---------------------------------------------------------------------------

function route() {
  if (!state.user) return;
  const hash = location.hash.replace(/^#\/?/, '');
  const [section, id] = hash.split('/');
  const name = section || 'overview';
  const activeRoute = id ? 'projects' : name;
  document.querySelectorAll('.nav a[data-route]').forEach((a) => a.classList.toggle('active', a.dataset.route === activeRoute));
  window.scrollTo(0, 0);

  if (name === 'projects' && id) return renderProject(id);
  if (name === 'projects') return renderProjects();
  if (name === 'activity') return renderActivity();
  if (name === 'guide') return renderGuide();
  return renderOverview();
}

window.addEventListener('hashchange', route);

function setBreadcrumbs(...parts) {
  $('breadcrumbs').innerHTML = parts
    .map((part, i) => (i === parts.length - 1 ? `<b>${esc(part.label)}</b>` : `<a href="${part.href}">${esc(part.label)}</a>`))
    .join('<span class="sep">/</span>');
}

// ---------------------------------------------------------------------------
// Pages
// ---------------------------------------------------------------------------

function projectRows(projects, compact = false) {
  return projects.map((p) => `
    <tr class="clickable" data-href="#/projects/${p.id}">
      <td><div class="project-cell">${tile(p)}<div><div class="name">${esc(p.name)}</div><div class="sub">${esc(p.analysis?.framework || 'Unknown')}</div></div></div></td>
      ${compact ? '' : `<td class="hide-sm">${language(p)}</td>`}
      <td>${miniRoute(p)}</td>
      <td class="hide-sm">${p.deploymentUrl
        ? `<a class="cell-link" href="${esc(p.deploymentUrl)}" target="_blank" rel="noopener">${icon('globe', 'sm')}${esc(shortUrl(p.deploymentUrl))}</a>`
        : p.repositoryUrl
          ? `<a class="cell-link" href="${esc(p.repositoryUrl)}" target="_blank" rel="noopener">${icon('branch', 'sm')}${esc(repoName(p.repositoryUrl))}</a>`
          : '<span class="subtle">None yet</span>'}</td>
      ${compact ? '' : `<td class="hide-sm subtle nowrap">${timeAgo(p.createdAt)}</td>`}
      <td class="right">${icon('arrow-right', 'sm row-arrow')}</td>
    </tr>`).join('');
}

function projectTable(projects, compact = false) {
  return `
    <table class="table">
      <thead><tr><th>Project</th>${compact ? '' : '<th class="hide-sm">Language</th>'}<th>Route</th><th class="hide-sm">Link</th>${compact ? '' : '<th class="hide-sm">Added</th>'}<th></th></tr></thead>
      <tbody>${projectRows(projects, compact)}</tbody>
    </table>`;
}

function emptyProjects() {
  return `
    <div class="empty">
      <h3>No projects yet</h3>
      <p>Upload a ZIP file of a project to get started. You can also drop the file anywhere on this page.</p>
      <button class="btn primary" data-action="new-project">${icon('plus', 'sm')}New project</button>
    </div>`;
}

const JOB_BADGES = {
  SUCCEEDED: ['ok', 'check', 'Published'],
  FAILED: ['error', 'alert', 'Failed to publish'],
  RUNNING: ['', 'refresh', 'Publishing'],
};

function feedItem(job) {
  const project = state.projects.find((p) => p.id === job.projectId);
  const [cls, glyph, verb] = JOB_BADGES[job.status] || ['', 'clock', job.status];
  const target = job.deploymentUrl ? shortUrl(job.deploymentUrl) : job.repositoryUrl ? repoName(job.repositoryUrl) : '';
  return `<li><span class="badge ${cls}">${icon(glyph)}</span>
    <p><b>${verb}</b> ${esc(project?.name || 'a deleted project')}${target ? `<br><span class="subtle">${esc(target)}</span>` : ''}</p>
    <time>${timeAgo(job.createdAt)}</time></li>`;
}

function plural(n, word) {
  return `${n} ${word}${n === 1 ? '' : 's'}`;
}

function renderOverview() {
  setBreadcrumbs({ label: 'Overview' });
  const p = state.projects;
  const count = (fn) => p.filter(fn).length;
  const first = state.user.displayName.split(' ')[0];
  const waiting = p.filter((x) => currentStop(x) !== -1);
  const summary = p.length
    ? `You have <b>${plural(p.length, 'project')}</b>. <b>${count((x) => x.repositoryUrl)}</b> on GitHub, <b>${count((x) => x.deploymentUrl)}</b> live and <b>${count((x) => x.portfolioPublic)}</b> on your portfolio.`
    : 'Nothing here yet. Start by uploading a project as a ZIP file.';
  $('content').innerHTML = `
    <div class="page-header">
      <div><h1>Hi ${esc(first)}</h1><p class="summary">${summary}</p></div>
    </div>
    <div class="overview-grid">
      <div>
        <div class="section-title"><h2>${waiting.length ? 'Still on the way' : 'Your projects'}</h2>${p.length ? '<a href="#/projects">All projects</a>' : ''}</div>
        <div class="panel">${p.length ? projectTable((waiting.length ? waiting : p).slice(0, 6), true) : emptyProjects()}</div>
      </div>
      <div>
        <div class="section-title"><h2>Recent publishes</h2></div>
        <div id="overviewFeed"><p class="subtle">Loading…</p></div>
      </div>
    </div>`;
  api('/publishing-jobs').then((jobs) => {
    const feed = $('overviewFeed');
    if (!feed) return;
    feed.innerHTML = jobs.length
      ? `<ul class="feed">${jobs.slice(0, 6).map(feedItem).join('')}</ul><p style="margin:12px 0 0"><a href="#/activity">See all activity</a></p>`
      : '<p class="muted" style="margin:0">Nothing published yet. When you send a project to GitHub it shows up here.</p>';
  }).catch(() => {});
}

function renderProjects() {
  setBreadcrumbs({ label: 'Projects' });
  $('content').innerHTML = `
    <div class="page-header">
      <div><h1>Projects</h1><p>${state.projects.length} project${state.projects.length === 1 ? '' : 's'} in your workspace.</p></div>
    </div>
    ${state.projects.length ? `
      <div class="toolbar">
        <input class="input" id="projectSearch" type="search" placeholder="Filter by name or framework">
        <select class="input" id="projectSort" aria-label="Sort">
          <option value="newest">Newest</option><option value="oldest">Oldest</option><option value="name">Name</option>
        </select>
      </div>
      <div class="panel" id="projectList">${projectTable(state.projects)}</div>` : `<div class="panel">${emptyProjects()}</div>`}`;

  const search = $('projectSearch');
  if (!search) return;
  const update = () => {
    const query = search.value.trim().toLowerCase();
    const sort = $('projectSort').value;
    const list = state.projects
      .filter((p) => [p.name, p.description, p.analysis?.framework, p.analysis?.language].join(' ').toLowerCase().includes(query))
      .sort((a, b) => (sort === 'name' ? a.name.localeCompare(b.name) : (new Date(b.createdAt) - new Date(a.createdAt)) * (sort === 'oldest' ? -1 : 1)));
    $('projectList').innerHTML = list.length ? projectTable(list) : '<div class="empty"><p>No projects match this filter.</p></div>';
  };
  search.addEventListener('input', update);
  $('projectSort').addEventListener('change', update);
}

async function renderActivity() {
  setBreadcrumbs({ label: 'Activity' });
  $('content').innerHTML = '<div class="page-header"><div><h1>Activity</h1><p>Every publish to GitHub, newest first.</p></div></div><div class="panel"><div class="empty"><p>Loading…</p></div></div>';
  let jobs;
  try {
    jobs = await api('/publishing-jobs');
  } catch (error) {
    return toast(error.message, true);
  }
  const statusLabel = { SUCCEEDED: '<span class="status ok">Published</span>', FAILED: '<span class="status error">Failed</span>', RUNNING: '<span class="status pending">Publishing</span>' };
  const rows = jobs.map((job) => {
    const project = state.projects.find((p) => p.id === job.projectId);
    let result = '<span class="subtle">In progress</span>';
    if (job.status === 'FAILED') result = `<span class="muted">${esc(job.errorMessage || 'Publishing failed.')}</span>`;
    if (job.status === 'SUCCEEDED') {
      result = `<a class="cell-link" href="${esc(job.repositoryUrl)}" target="_blank" rel="noopener">${icon('branch', 'sm')}${esc(repoName(job.repositoryUrl))}</a>`;
      if (job.deploymentUrl) result += `<br><a class="cell-link" href="${esc(job.deploymentUrl)}" target="_blank" rel="noopener">${icon('globe', 'sm')}${esc(shortUrl(job.deploymentUrl))}</a>`;
      if (job.note) result += `<div class="sub">${esc(job.note)}</div>`;
    }
    return `<tr>
      <td>${project ? `<a href="#/projects/${project.id}" class="name">${esc(project.name)}</a>` : '<span class="subtle">Deleted project</span>'}</td>
      <td>${statusLabel[job.status] || esc(job.status)}</td>
      <td>${result}</td>
      <td class="hide-sm subtle">${timeAgo(job.createdAt)}</td>
    </tr>`;
  }).join('');
  $('content').querySelector('.panel').innerHTML = jobs.length
    ? `<table class="table"><thead><tr><th>Project</th><th>Status</th><th>Result</th><th class="hide-sm">When</th></tr></thead><tbody>${rows}</tbody></table>`
    : '<div class="empty"><h3>Nothing published yet</h3><p>When you publish a project to GitHub it will show up here.</p></div>';
}

function renderGuide() {
  setBreadcrumbs({ label: 'Guide' });
  $('content').innerHTML = `
    <div class="page-header"><div><h1>Guide</h1><p>How to get a project from your computer to a live link.</p></div></div>
    <div class="doc">
      <ol>
        <li><b>Zip your project.</b> You don't need to remove node_modules, build output or .env files. They are skipped automatically.</li>
        <li><b>Upload it.</b> HaroLaunch detects the language, framework and build tool, and writes a README you can edit.</li>
        <li><b>Create a GitHub token.</b> Use a <a href="https://github.com/settings/personal-access-tokens/new" target="_blank" rel="noopener">fine-grained personal access token</a> with read and write access to Administration, Contents and Pages. It is only used for the publish you start.</li>
        <li><b>Publish.</b> Static sites published to a public repository are deployed to GitHub Pages automatically. For React, Vue or Spring Boot projects, open the project and use the Vercel or Netlify button. Build settings are already in the repository.</li>
        <li><b>Share it.</b> Turn on "Show on portfolio" for the projects you want on your public page.</li>
      </ol>
      <div class="notice">${icon('alert')}<div>Uploaded code is never run on the HaroLaunch server. Builds happen on GitHub Pages or the host you choose.</div></div>
    </div>`;
}

function stepper(project) {
  const details = [
    esc(project.originalFilename || ''),
    project.repositoryUrl ? esc(repoName(project.repositoryUrl)) : 'Not published yet',
    project.deploymentUrl ? esc(shortUrl(project.deploymentUrl)) : 'Not online yet',
    project.portfolioPublic ? 'Listed on your page' : 'Not listed',
  ];
  const actions = [
    '',
    '<button class="btn primary stop-action" data-stop="github">Publish to GitHub</button>',
    `<button class="btn stop-action" data-stop="live">${project.repositoryUrl ? 'Choose a host' : 'Add a URL'}</button>`,
    '<button class="btn stop-action" data-stop="portfolio">Add to portfolio</button>',
  ];
  const next = currentStop(project);
  return `<ol class="route large">${STAGES.map((stage, i) => `
    <li class="stop ${stopClass(project, i)}"><span class="station"></span>
      <b>${stage.label}</b><small>${details[i]}</small>${i === next ? actions[i] : ''}</li>`).join('')}</ol>`;
}

function bindStopActions(project) {
  document.querySelectorAll('.stop-action').forEach((button) => {
    button.onclick = () => {
      const stop = button.dataset.stop;
      if (stop === 'github') openPublish(project);
      if (stop === 'live') (project.repositoryUrl ? openDeploymentGuide : openDeploymentUrl)(project);
      if (stop === 'portfolio') setPortfolio(project, true).then(() => route());
    };
  });
}

async function renderProject(id) {
  let project = state.projects.find((p) => p.id === id);
  try {
    project = await api('/projects/' + id);
  } catch (error) {
    if (!project) {
      setBreadcrumbs({ label: 'Projects', href: '#/projects' }, { label: 'Not found' });
      $('content').innerHTML = '<div class="empty"><h3>Project not found</h3><p>It may have been deleted.</p><a class="btn" href="#/projects">Back to projects</a></div>';
      return;
    }
  }
  const a = project.analysis || {};
  setBreadcrumbs({ label: 'Projects', href: '#/projects' }, { label: project.name });

  let deploySection;
  if (a.staticSite && !project.deploymentUrl) {
    deploySection = '<p>This is a static site. Publish it to a public repository and it will be deployed to GitHub Pages automatically.</p>';
  } else if (!project.repositoryUrl) {
    deploySection = '<p>Publish the project to GitHub first. You can then deploy it to Vercel or Netlify in one step.</p>';
  } else if (!a.staticSite) {
    const repo = encodeURIComponent(project.repositoryUrl);
    deploySection = `<p>Import the repository into a host. Build settings are included in the repository.</p>
      <div class="button-row">
        <a class="btn" target="_blank" rel="noopener" href="https://vercel.com/new/clone?repository-url=${repo}">Deploy to Vercel</a>
        <a class="btn" target="_blank" rel="noopener" href="https://app.netlify.com/start/deploy?repository=${repo}">Deploy to Netlify</a>
      </div>`;
  } else {
    deploySection = '<p>Deployed with GitHub Pages.</p>';
  }

  $('content').innerHTML = `
    <div class="page-header">
      <div class="project-cell">${tile(project, 'lg')}<div><h1>${esc(project.name)}</h1><p>${esc(project.description || 'No description.')}</p></div></div>
      <div class="actions">
        <button class="btn" data-action="download">${icon('download', 'sm')}Download</button>
        <button class="btn danger" data-action="delete">${icon('trash', 'sm')}Delete</button>
        <button class="btn primary" data-action="publish">${icon('branch', 'sm')}${project.repositoryUrl ? 'Publish again' : 'Publish to GitHub'}</button>
      </div>
    </div>
    ${stepper(project)}
    <div class="detail">
      <div>
      ${project.deploymentUrl ? `<div class="preview-panel">
        <div class="preview-meta"><h2>Live site</h2><a class="btn" href="${esc(project.deploymentUrl)}" target="_blank" rel="noopener">${icon('external', 'sm')}Visit</a></div>
        ${browserPreview(project.deploymentUrl)}
      </div>` : ''}
      <div class="panel">
        <div class="panel-header">
          <h2>README.md</h2>
          <div class="button-row">
            <button class="btn ghost" data-action="regenerate" title="Rebuild from the detected stack and current links">${icon('refresh', 'sm')}Regenerate</button>
            <button class="btn" data-action="edit-readme">${icon('edit', 'sm')}Edit</button>
          </div>
        </div>
        <div class="markdown">${renderMarkdown(project.readme)}</div>
      </div>
      </div>
      <div class="panel">
        <div class="side-section">
          <h3>Details</h3>
          <dl class="kv">
            <div><dt>Framework</dt><dd>${esc(a.framework || 'Unknown')}</dd></div>
            <div><dt>Language</dt><dd>${esc(a.language || 'Unknown')}</dd></div>
            <div><dt>Build tool</dt><dd>${esc(a.buildTool || 'Unknown')}</dd></div>
            <div><dt>Run with</dt><dd><code>${esc(a.runCommand || 'See project files')}</code></dd></div>
            <div><dt>Uploaded</dt><dd>${esc(project.originalFilename)}<div class="subtle">${timeAgo(project.createdAt)}</div></dd></div>
          </dl>
          <details class="files"><summary>${(a.detectedFiles || []).length} key files detected</summary><ul>${(a.detectedFiles || []).map((f) => `<li>${esc(f)}</li>`).join('')}</ul></details>
        </div>
        <div class="side-section">
          <h3>Links</h3>
          <dl class="kv">
            <div><dt>Repository</dt><dd>${project.repositoryUrl ? `<a href="${esc(project.repositoryUrl)}" target="_blank" rel="noopener">${esc(repoName(project.repositoryUrl))}</a>` : '<span class="subtle">Not published</span>'}</dd></div>
            <div><dt>Deployment</dt><dd>${project.deploymentUrl
              ? `<a href="${esc(project.deploymentUrl)}" target="_blank" rel="noopener">${esc(shortUrl(project.deploymentUrl))}</a><div id="liveStatus" class="subtle">Checking…</div>`
              : '<span class="subtle">None</span>'}</dd></div>
          </dl>
          <div class="button-row" style="margin-top:10px">
            <button class="btn ghost" data-action="set-url">${project.deploymentUrl ? 'Change URL' : 'Add URL'}</button>
            <button class="btn ghost" data-action="guide">Deployment guide</button>
          </div>
        </div>
        <div class="side-section">
          <h3>Deploy</h3>
          ${deploySection}
        </div>
        <div class="side-section">
          <label class="row-between" style="display:flex;align-items:center;justify-content:space-between;gap:12px;cursor:pointer">
            <span><b style="font-weight:500">Show on portfolio</b><br><span class="subtle" style="font-size:12.5px">Visible on your public page</span></span>
            <span class="switch"><input type="checkbox" id="portfolioToggle" ${project.portfolioPublic ? 'checked' : ''}><span></span></span>
          </label>
        </div>
      </div>
    </div>`;

  const content = $('content');
  content.querySelector('[data-action="download"]').onclick = () => downloadArchive(project);
  content.querySelector('[data-action="delete"]').onclick = () => deleteProject(project);
  content.querySelector('[data-action="publish"]').onclick = () => openPublish(project);
  content.querySelector('[data-action="regenerate"]').onclick = () => regenerateReadme(project);
  content.querySelector('[data-action="edit-readme"]').onclick = () => openReadmeEditor(project);
  content.querySelector('[data-action="set-url"]').onclick = () => openDeploymentUrl(project);
  content.querySelector('[data-action="guide"]').onclick = () => openDeploymentGuide(project);
  $('portfolioToggle').onchange = (event) => setPortfolio(project, event.target.checked);
  bindStopActions(project);
  requestAnimationFrame(fitPreviews);

  if (project.deploymentUrl) {
    api(`/projects/${project.id}/deployment/status`).then((health) => {
      const el = $('liveStatus');
      if (!el) return;
      el.innerHTML = health.live
        ? '<span class="status ok">Responding</span>'
        : `<span class="status error">Not responding${health.statusCode ? ` (HTTP ${health.statusCode})` : ''}</span>`;
    }).catch(() => {});
  }
}

// Row clicks and empty-state buttons
$('content').addEventListener('click', (event) => {
  if (event.target.closest('a, button')) {
    if (event.target.closest('[data-action="new-project"]')) openUpload();
    return;
  }
  const row = event.target.closest('tr[data-href]');
  if (row) location.hash = row.dataset.href;
});

// ---------------------------------------------------------------------------
// Dialogs
// ---------------------------------------------------------------------------

function openDialog(html, wide = false) {
  $('dialogBox').className = 'dialog' + (wide ? ' wide' : '');
  $('dialogBox').innerHTML = html;
  $('dialog').classList.add('open');
  const first = $('dialogBox').querySelector('input:not([type=hidden]), textarea, select');
  if (first) first.focus();
}

function closeDialog() {
  $('dialog').classList.remove('open');
}

$('dialog').addEventListener('click', (event) => {
  if (event.target === $('dialog') || event.target.closest('[data-close]')) closeDialog();
});

function replaceProject(updated) {
  state.projects = state.projects.map((p) => (p.id === updated.id ? updated : p));
}

function openUpload(file) {
  openDialog(`
    <form id="uploadForm">
      <div class="dialog-header"><h2>New project</h2><p>Upload a ZIP file of your project. Up to 100 MB.</p></div>
      <div class="dialog-body">
        <label class="dropzone" id="dropzone">
          ${icon('upload')}
          <b id="fileName">Choose a ZIP file</b>
          <small>or drag it here</small>
          <input type="file" name="file" id="fileInput" accept=".zip,application/zip" hidden required>
        </label>
        <div class="field" style="margin-top:16px"><label for="projectName">Name</label><input id="projectName" name="name" maxlength="120" placeholder="Taken from the file name if empty"></div>
        <div class="field"><label for="projectDescription">Description</label><input id="projectDescription" name="description" maxlength="1000" placeholder="One sentence about what it does"></div>
        <div class="form-error" id="uploadError"></div>
      </div>
      <div class="dialog-footer"><button type="button" class="btn" data-close>Cancel</button><button class="btn primary" id="uploadSubmit">Upload</button></div>
    </form>`);

  const input = $('fileInput');
  const zone = $('dropzone');
  const showFile = () => { $('fileName').textContent = input.files[0]?.name || 'Choose a ZIP file'; };
  input.addEventListener('change', showFile);
  zone.addEventListener('dragover', (e) => { e.preventDefault(); zone.classList.add('over'); });
  zone.addEventListener('dragleave', () => zone.classList.remove('over'));
  zone.addEventListener('drop', (e) => {
    e.preventDefault();
    zone.classList.remove('over');
    if (e.dataTransfer.files[0]) { input.files = e.dataTransfer.files; showFile(); }
  });
  if (file) {
    const transfer = new DataTransfer();
    transfer.items.add(file);
    input.files = transfer.files;
    showFile();
  }

  $('uploadForm').addEventListener('submit', async (event) => {
    event.preventDefault();
    if (!input.files[0]) { $('uploadError').textContent = 'Choose a ZIP file to upload.'; return; }
    const button = $('uploadSubmit');
    button.disabled = true;
    button.textContent = 'Uploading…';
    try {
      const project = await api('/projects', { method: 'POST', body: new FormData(event.target) });
      state.projects.unshift(project);
      closeDialog();
      location.hash = '#/projects/' + project.id;
    } catch (error) {
      $('uploadError').textContent = error.message;
      button.disabled = false;
      button.textContent = 'Upload';
    }
  });
}

function slugify(name) {
  return name.toLowerCase().replace(/[^a-z0-9._-]+/g, '-').replace(/^-+|-+$/g, '');
}

function openPublish(project) {
  const isStatic = !!project.analysis?.staticSite;
  openDialog(`
    <form id="publishForm">
      <div class="dialog-header"><h2>Publish to GitHub</h2><p>Your code is pushed to the repository in a single commit.</p></div>
      <div class="dialog-body">
        ${isStatic ? `<div class="notice success">${icon('check')}<div>Static site. If the repository is public it will be deployed to GitHub Pages after publishing.</div></div>` : ''}
        <div class="field">
          <label for="githubToken">GitHub token</label>
          <input id="githubToken" name="githubToken" type="password" autocomplete="off" required>
          <div class="hint">Fine-grained token with Administration, Contents and Pages access. Not stored.</div>
        </div>
        <div class="field">
          <label for="destination">Repository</label>
          <select id="destination" name="destination"><option value="new">Create a new repository</option><option value="existing">Use an existing repository</option></select>
        </div>
        <div id="newRepoFields">
          <div class="field"><label for="repositoryName">Repository name</label><input id="repositoryName" name="repositoryName" value="${esc(slugify(project.name))}" maxlength="100"></div>
          <div class="field"><label for="repoDescription">Description</label><input id="repoDescription" name="description" value="${esc(project.description || '')}" maxlength="500"></div>
          <label class="checkbox"><input type="checkbox" name="isPrivate" ${isStatic ? '' : 'checked'}> Private repository</label>
        </div>
        <div id="existingRepoFields" class="hidden">
          <div class="field"><label for="existingRepository">Repository</label><input id="existingRepository" name="existingRepository" placeholder="owner/name" maxlength="150"><div class="hint">Files that are not in your upload are kept.</div></div>
        </div>
        <div class="field" style="margin-top:14px"><label for="branch">Branch</label><input id="branch" name="branch" placeholder="Default branch" maxlength="100"></div>
        <div class="form-error" id="publishError"></div>
      </div>
      <div class="dialog-footer"><button type="button" class="btn" data-close>Cancel</button><button class="btn primary" id="publishSubmit">Publish</button></div>
    </form>`);

  const form = $('publishForm');
  form.elements.destination.addEventListener('change', () => {
    const existing = form.elements.destination.value === 'existing';
    $('newRepoFields').classList.toggle('hidden', existing);
    $('existingRepoFields').classList.toggle('hidden', !existing);
  });

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    const data = Object.fromEntries(new FormData(form));
    const existing = data.destination === 'existing';
    const body = {
      githubToken: data.githubToken,
      repositoryName: existing ? '' : data.repositoryName,
      existingRepository: existing ? data.existingRepository : '',
      description: data.description || '',
      branch: data.branch || '',
      isPrivate: data.isPrivate === 'on',
    };
    $('publishSubmit').disabled = true;
    try {
      const job = await api(`/projects/${project.id}/publish/github`, { method: 'POST', body: JSON.stringify(body) });
      showPublishProgress(job.id, project);
    } catch (error) {
      $('publishError').textContent = error.message;
      $('publishSubmit').disabled = false;
    }
  });
}

async function showPublishProgress(jobId, project) {
  openDialog(`
    <div class="dialog-header"><h2>Publishing ${esc(project.name)}</h2><p>Creating the repository and uploading files. This usually takes less than a minute.</p></div>
    <div class="dialog-body" id="publishStatus"><div class="progress-bar"><span></span></div><div class="subtle" style="font-size:12.5px">You can close this window. The result will appear under Activity.</div></div>
    <div class="dialog-footer"><button class="btn" data-close>Close</button></div>`);

  for (let attempt = 0; attempt < 120; attempt++) {
    await new Promise((resolve) => setTimeout(resolve, 2000));
    let job;
    try {
      job = await api('/publishing-jobs/' + jobId);
    } catch (error) {
      return;
    }
    if (job.status === 'RUNNING') continue;

    await loadProjects();
    const dialogOpen = $('dialog').classList.contains('open') && $('publishStatus');
    if (job.status === 'SUCCEEDED') {
      if (dialogOpen) {
        $('publishStatus').innerHTML = `
          <div class="notice success">${icon('check')}<div>Published to GitHub.</div></div>
          <dl class="kv">
            <div><dt>Repository</dt><dd><a href="${esc(job.repositoryUrl)}" target="_blank" rel="noopener">${esc(repoName(job.repositoryUrl))}</a></dd></div>
            ${job.deploymentUrl ? `<div><dt>Live site</dt><dd><a href="${esc(job.deploymentUrl)}" target="_blank" rel="noopener">${esc(shortUrl(job.deploymentUrl))}</a><div class="subtle">GitHub Pages can take a minute to serve the first build.</div></dd></div>` : ''}
          </dl>
          ${job.note ? `<p class="muted" style="font-size:13px">${esc(job.note)}</p>` : ''}`;
      } else {
        toast('Published ' + project.name + ' to GitHub.');
      }
    } else {
      if (dialogOpen) $('publishStatus').innerHTML = `<div class="notice error">${icon('alert')}<div>${esc(job.errorMessage || 'Publishing failed.')}</div></div>`;
      else toast(job.errorMessage || 'Publishing failed.', true);
    }
    if (location.hash === '#/projects/' + project.id) route();
    return;
  }
  toast('Publishing is taking longer than usual. Check Activity for the result.');
}

function openReadmeEditor(project) {
  openDialog(`
    <form id="readmeForm">
      <div class="dialog-header"><h2>Edit README</h2><p>Markdown. This file replaces any README in your upload when you publish.</p></div>
      <div class="dialog-body"><div class="field"><textarea name="readme" maxlength="50000" required>${esc(project.readme)}</textarea></div></div>
      <div class="dialog-footer"><button type="button" class="btn" data-close>Cancel</button><button class="btn primary">Save</button></div>
    </form>`, true);
  $('readmeForm').addEventListener('submit', async (event) => {
    event.preventDefault();
    try {
      const updated = await api(`/projects/${project.id}/readme`, { method: 'PUT', body: JSON.stringify({ readme: event.target.elements.readme.value }) });
      replaceProject(updated);
      closeDialog();
      route();
      toast('README saved.');
    } catch (error) {
      toast(error.message, true);
    }
  });
}

async function regenerateReadme(project) {
  try {
    const updated = await api(`/projects/${project.id}/readme/regenerate`, { method: 'POST' });
    replaceProject(updated);
    route();
    toast('README regenerated.');
  } catch (error) {
    toast(error.message, true);
  }
}

function openDeploymentUrl(project) {
  openDialog(`
    <form id="urlForm">
      <div class="dialog-header"><h2>Deployment URL</h2><p>The address where this project is running.</p></div>
      <div class="dialog-body"><div class="field"><label for="deploymentUrl">URL</label><input id="deploymentUrl" name="deploymentUrl" type="url" placeholder="https://" value="${esc(project.deploymentUrl || '')}" required></div></div>
      <div class="dialog-footer"><button type="button" class="btn" data-close>Cancel</button><button class="btn primary">Save</button></div>
    </form>`);
  $('urlForm').addEventListener('submit', async (event) => {
    event.preventDefault();
    try {
      const updated = await api(`/projects/${project.id}/deployment`, { method: 'PUT', body: JSON.stringify({ deploymentUrl: event.target.elements.deploymentUrl.value.trim() }) });
      replaceProject(updated);
      closeDialog();
      route();
    } catch (error) {
      toast(error.message, true);
    }
  });
}

async function openDeploymentGuide(project) {
  let guide;
  try {
    guide = await api(`/projects/${project.id}/deployment-guide`);
  } catch (error) {
    return toast(error.message, true);
  }
  const blocks = [['Build command', guide.buildCommand], ['Output directory', guide.outputDirectory], ['netlify.toml', guide.netlifyConfig], ['vercel.json', guide.vercelConfig], ['Dockerfile', guide.dockerfile]]
    .filter(([, value]) => value)
    .map(([label, value]) => `<div class="field"><label>${esc(label)}</label><pre class="code-block">${esc(value)}</pre></div>`)
    .join('');
  openDialog(`
    <div class="dialog-header"><h2>Deployment guide</h2><p>${esc(project.analysis?.framework || 'Project')}</p></div>
    <div class="dialog-body">
      <div class="field"><label>Steps</label><pre class="code-block" style="font-family:var(--sans)">${esc(guide.instructions)}</pre></div>
      ${blocks}
    </div>
    <div class="dialog-footer">
      ${guide.vercelDeployUrl ? `<a class="btn" target="_blank" rel="noopener" href="${esc(guide.vercelDeployUrl)}">Deploy to Vercel</a><a class="btn" target="_blank" rel="noopener" href="${esc(guide.netlifyDeployUrl)}">Deploy to Netlify</a>` : ''}
      <button class="btn primary" data-close>Done</button>
    </div>`, true);
}

async function setPortfolio(project, visible) {
  try {
    replaceProject(await api(`/projects/${project.id}/portfolio`, { method: 'PUT', body: JSON.stringify({ publiclyVisible: visible }) }));
    toast(visible ? 'Shown on your portfolio.' : 'Hidden from your portfolio.');
    const updated = state.projects.find((p) => p.id === project.id);
    const steps = document.querySelector('.route.large');
    if (updated && steps) { steps.outerHTML = stepper(updated); bindStopActions(updated); }
  } catch (error) {
    toast(error.message, true);
    route();
  }
}

async function downloadArchive(project) {
  try {
    const response = await fetch(`${API}/projects/${project.id}/archive`, { headers: { Authorization: 'Bearer ' + state.token } });
    if (!response.ok) throw new Error('The archive could not be downloaded.');
    const url = URL.createObjectURL(await response.blob());
    const link = Object.assign(document.createElement('a'), { href: url, download: project.originalFilename || 'project.zip' });
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(url), 30000);
  } catch (error) {
    toast(error.message, true);
  }
}

function deleteProject(project) {
  openDialog(`
    <div class="dialog-header"><h2>Delete project</h2><p>This removes <b>${esc(project.name)}</b> and its uploaded archive from HaroLaunch. Your GitHub repository is not affected.</p></div>
    <div class="dialog-footer"><button class="btn" data-close>Cancel</button><button class="btn danger" id="confirmDelete">Delete project</button></div>`);
  $('confirmDelete').addEventListener('click', async () => {
    try {
      await api('/projects/' + project.id, { method: 'DELETE' });
      state.projects = state.projects.filter((p) => p.id !== project.id);
      closeDialog();
      location.hash = '#/projects';
      toast('Project deleted.');
    } catch (error) {
      toast(error.message, true);
    }
  });
}

$('newProject').addEventListener('click', () => openUpload());

// ---------------------------------------------------------------------------
// Command menu (Ctrl+K)
// ---------------------------------------------------------------------------

const command = { items: [], selected: 0 };

function commandItems(query) {
  const actions = [
    { label: 'New project', icon: 'plus', run: () => openUpload() },
    { label: 'Go to Overview', icon: 'home', run: () => { location.hash = '#/'; } },
    { label: 'Go to Projects', icon: 'folder', run: () => { location.hash = '#/projects'; } },
    { label: 'Go to Activity', icon: 'clock', run: () => { location.hash = '#/activity'; } },
    { label: 'Open public portfolio', icon: 'user', run: () => window.open($('portfolioLink').href, '_blank', 'noopener') },
  ];
  const projects = state.projects.map((p) => ({ label: p.name, hint: p.analysis?.framework, icon: 'folder', run: () => { location.hash = '#/projects/' + p.id; } }));
  const q = query.trim().toLowerCase();
  const match = (item) => !q || (item.label + ' ' + (item.hint || '')).toLowerCase().includes(q);
  return [...projects.filter(match), ...actions.filter(match)];
}

function drawCommand() {
  command.items = commandItems($('commandInput').value).slice(0, 10);
  command.selected = Math.min(command.selected, Math.max(command.items.length - 1, 0));
  $('commandList').innerHTML = command.items.length
    ? command.items.map((item, i) => `<li data-index="${i}" class="${i === command.selected ? 'selected' : ''}">${icon(item.icon)}${esc(item.label)}${item.hint ? `<small>${esc(item.hint)}</small>` : ''}</li>`).join('')
    : '<li class="subtle">No results</li>';
}

function openCommand() {
  if ($('app').classList.contains('hidden')) return;
  $('command').classList.add('open');
  $('commandInput').value = '';
  command.selected = 0;
  drawCommand();
  $('commandInput').focus();
}

function closeCommand() {
  $('command').classList.remove('open');
}

function runCommand() {
  const item = command.items[command.selected];
  closeCommand();
  if (item) item.run();
}

$('openCommand').addEventListener('click', openCommand);
$('commandInput').addEventListener('input', () => { command.selected = 0; drawCommand(); });
$('commandInput').addEventListener('keydown', (event) => {
  if (event.key === 'ArrowDown') { command.selected = Math.min(command.selected + 1, command.items.length - 1); drawCommand(); event.preventDefault(); }
  if (event.key === 'ArrowUp') { command.selected = Math.max(command.selected - 1, 0); drawCommand(); event.preventDefault(); }
  if (event.key === 'Enter') { runCommand(); event.preventDefault(); }
});
$('commandList').addEventListener('click', (event) => {
  const li = event.target.closest('li[data-index]');
  if (li) { command.selected = Number(li.dataset.index); runCommand(); }
});
$('command').addEventListener('click', (event) => { if (event.target === $('command')) closeCommand(); });

document.addEventListener('keydown', (event) => {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k') {
    event.preventDefault();
    $('command').classList.contains('open') ? closeCommand() : openCommand();
  } else if (event.key === 'Escape') {
    closeCommand();
    closeDialog();
  } else if (!event.ctrlKey && !event.metaKey && !event.altKey && appVisible() && !isTyping(event.target) && !$('dialog').classList.contains('open')) {
    if (event.key === 'n') { event.preventDefault(); openUpload(); }
    if (event.key === '/') {
      event.preventDefault();
      if ($('projectSearch')) $('projectSearch').focus();
      else openCommand();
    }
  }
});

function isTyping(element) {
  return element.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(element.tagName);
}

// ---------------------------------------------------------------------------
// Drop a ZIP anywhere to start a new project
// ---------------------------------------------------------------------------

let dragDepth = 0;
const hasFiles = (event) => Array.from(event.dataTransfer?.types || []).includes('Files');
const appVisible = () => !$('app').classList.contains('hidden');

window.addEventListener('dragenter', (event) => {
  if (!hasFiles(event) || !appVisible() || $('dialog').classList.contains('open')) return;
  dragDepth++;
  $('dropHint').classList.add('open');
});
window.addEventListener('dragleave', () => {
  dragDepth = Math.max(0, dragDepth - 1);
  if (!dragDepth) $('dropHint').classList.remove('open');
});
window.addEventListener('dragover', (event) => { if (hasFiles(event)) event.preventDefault(); });
window.addEventListener('drop', (event) => {
  if (!hasFiles(event) || $('dialog').classList.contains('open')) return;
  event.preventDefault();
  dragDepth = 0;
  $('dropHint').classList.remove('open');
  if (!appVisible()) return;
  const file = Array.from(event.dataTransfer.files).find((f) => /\.zip$/i.test(f.name));
  if (file) openUpload(file);
  else toast('Only .zip files can be uploaded.', true);
});

start();
