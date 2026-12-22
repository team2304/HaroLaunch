'use strict';
// The public page of a developer: /u/their-name

const safeUrl = (url) => (/^https:\/\//.test(url || '') ? url : null);

const fromPath = location.pathname.startsWith('/u/') ? decodeURIComponent(location.pathname.slice(3).replace(/\/$/, '')) : null;
const slug = fromPath || new URLSearchParams(location.search).get('profile');
const list = document.getElementById('projects');

const andList = (items) => (items.length > 1 ? items.slice(0, -1).join(', ') + ' and ' + items[items.length - 1] : items.join(''));

function fit() {
  document.querySelectorAll('.shot iframe').forEach((f) => { f.style.transform = `scale(${f.parentElement.clientWidth / 1280})`; });
}
window.addEventListener('resize', fit);

function card(p) {
  const repo = safeUrl(p.repositoryUrl);
  const site = safeUrl(p.deploymentUrl);
  const langs = languages(p.language);
  const date = p.publishedAt ? new Date(p.publishedAt) : null;
  const top = site
    ? `<div class="frame"><div class="frame-bar"><i></i><i></i><i></i><span>${esc(shortUrl(site))}</span></div>
         <div class="shot"><iframe src="${esc(site)}" sandbox="allow-scripts" loading="lazy" tabindex="-1" referrerpolicy="no-referrer" title="Preview of ${esc(p.name)}"></iframe></div></div>`
    : `<div class="shot blank" style="--h:${hue(p.name)}"><b>${esc(initials(p.name))}</b></div>`;
  return `
    <article class="project">
      ${top}
      <div class="body">
        <h2>${esc(p.name)}</h2>
        <p>${esc(p.description || '')}</p>
        ${langs.length ? `<div class="lang-bar">${langs.map((l) => `<span style="--lc:${languageColor(l)}"></span>`).join('')}</div>` : ''}
        <div class="meta">
          ${langs[0] ? `<span class="lang" style="--lc:${languageColor(langs[0])}">${esc(langs[0])}</span>` : ''}
          ${known(p.framework) ? `<span>${esc(p.framework)}</span>` : ''}
          ${date ? `<time>${date.toLocaleDateString(undefined, { month: 'short', year: 'numeric' })}</time>` : ''}
        </div>
        ${repo || site ? `<div class="links">
          ${site ? `<a class="btn primary" href="${esc(site)}" target="_blank" rel="noopener"><span class="dot"></span>Visit site</a>` : ''}
          ${repo ? `<a class="btn" href="${esc(repo)}" target="_blank" rel="noopener">Read the code</a>` : ''}
        </div>` : ''}
      </div>
    </article>`;
}

function render(profile) {
  document.title = profile.displayName + ' | Projects';
  document.getElementById('name').textContent = profile.displayName;
  const avatar = document.getElementById('avatar');
  avatar.textContent = initials(profile.displayName);
  avatar.style.setProperty('--h', hue(profile.displayName));
  const projects = profile.projects;
  const live = projects.filter((p) => safeUrl(p.deploymentUrl)).length;
  const langs = [...new Set(projects.flatMap((p) => languages(p.language).slice(0, 1)))];
  document.getElementById('summary').textContent = projects.length
    ? `${projects.length} project${projects.length === 1 ? '' : 's'} I have built${live ? `, ${live} of them running online` : ''}.${langs.length ? ` Mostly ${andList(langs)}.` : ''}`
    : 'Nothing published yet.';
  const stack = [...new Set(projects.flatMap((p) => [...languages(p.language), p.framework, p.buildTool]).filter(isTool))];
  document.getElementById('topics').innerHTML = stack.map((t) => `<span class="topic">${esc(t)}</span>`).join('');
  list.innerHTML = projects.length
    ? `<div class="grid">${projects.map(card).join('')}</div>`
    : '<p class="message">No projects have been shared here yet.</p>';
  requestAnimationFrame(fit);
}

async function load() {
  if (!slug) {
    list.innerHTML = '<p class="message">No profile was specified.</p>';
    return;
  }
  try {
    const response = await fetch('/api/v1/portfolio/' + encodeURIComponent(slug));
    if (!response.ok) throw new Error(response.status === 404 ? 'This profile does not exist.' : 'This page could not be loaded.');
    render(await response.json());
  } catch (error) {
    list.innerHTML = `<p class="message">${esc(error.message)}</p>`;
  }
}

load();
