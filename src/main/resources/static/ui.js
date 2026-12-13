/* HaroLaunch — interaction layer.
   Spotlight cards, hero depth + terminal, count-ups, scroll reveals, ⌘K command palette,
   drop-anywhere upload and the publish launch sequence. Uses globals from index.html
   (projects, setPage, openUpload, openProject, openPublish, api, loadProjects, renderDetail, chosen, esc, toast). */
(() => {
  const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;
  const finePointer = matchMedia('(pointer: fine)').matches;
  const $ = id => document.getElementById(id);

  /* ---------- Spotlight: cards light up where the cursor is ---------- */
  if (finePointer) {
    document.addEventListener('pointermove', e => {
      const card = e.target.closest?.('.card, .detail-panel');
      if (!card) return;
      const r = card.getBoundingClientRect();
      card.style.setProperty('--x', (e.clientX - r.left) + 'px');
      card.style.setProperty('--y', (e.clientY - r.top) + 'px');
    }, { passive: true });
  }

  /* ---------- Landing hero: depth parallax, sparks, typed deploy log ---------- */
  const hero = document.querySelector('.auth-hero');
  if (hero) {
    const term = hero.querySelector('.terminal');
    if (finePointer && !reduced) {
      hero.addEventListener('pointermove', e => {
        const r = hero.getBoundingClientRect();
        const px = (e.clientX - r.left) / r.width, py = (e.clientY - r.top) / r.height;
        hero.style.setProperty('--mx', (px * 100) + '%');
        hero.style.setProperty('--my', (py * 100) + '%');
        if (term) { term.style.setProperty('--ry', ((px - .5) * 8) + 'deg'); term.style.setProperty('--rx', ((.5 - py) * 6) + 'deg'); }
      }, { passive: true });
    }
    const sparks = hero.querySelector('.depth-5');
    if (sparks && !reduced) {
      for (let i = 0; i < 18; i++) {
        const s = document.createElement('span');
        s.className = 'spark';
        s.style.left = (Math.random() * 100) + '%';
        s.style.setProperty('--dx', ((Math.random() - .5) * 120) + 'px');
        s.style.animationDuration = (7 + Math.random() * 9) + 's';
        s.style.animationDelay = (-Math.random() * 12) + 's';
        sparks.appendChild(s);
      }
    }
    const body = hero.querySelector('.term-body');
    const script = [
      ['<span class="p">$</span> harolaunch launch ./portfolio-site.zip', 900],
      ['<span class="dim">  unpacking   </span>14 files · skipped node_modules, .env', 420],
      ['<span class="dim">  analyzing   </span>Static website · HTML/CSS/JS', 420],
      ['<span class="dim">  readme      </span>generated with run instructions', 420],
      ['<span class="ok">  ✓</span> pushed     github.com/you/portfolio-site', 520],
      ['<span class="ok">  ✓</span> pages      enabled on main', 520],
      ['<span class="ok">  ✓</span> live       <span class="url">https://you.github.io/portfolio-site/</span>', 700],
      ['<span class="ok">  ✓</span> portfolio  added to /u/you', 2600],
    ];
    if (body) {
      if (reduced) body.innerHTML = script.map(l => l[0]).join('<br>');
      else {
        let line = 0;
        const step = () => {
          if (!document.body.contains(body) || $('authScreen').classList.contains('hidden')) return setTimeout(step, 1500);
          if (line === 0) body.innerHTML = '';
          if (line >= script.length) { line = 0; return setTimeout(step, 300); }
          const [html, wait] = script[line++];
          const old = body.querySelector('.caret'); if (old) old.remove();
          body.insertAdjacentHTML('beforeend', (line > 1 ? '<br>' : '') + html + ' <span class="caret"></span>');
          setTimeout(step, wait);
        };
        setTimeout(step, 900);
      }
    }
  }

  /* ---------- Page transitions, count-ups and reveals on every render ---------- */
  const content = $('pageContent');
  const countUp = el => {
    const target = Number(el.dataset.count || 0);
    if (reduced || target === 0) { el.textContent = target; return; }
    const start = performance.now(), dur = 900;
    const tick = now => {
      const t = Math.min(1, (now - start) / dur);
      el.textContent = Math.round(target * (1 - Math.pow(1 - t, 3)));
      if (t < 1) requestAnimationFrame(tick);
    };
    requestAnimationFrame(tick);
  };
  const io = 'IntersectionObserver' in window ? new IntersectionObserver(entries => entries.forEach(en => {
    if (en.isIntersecting) { en.target.classList.add('in'); io.unobserve(en.target); }
  }), { threshold: .08 }) : null;
  const enhance = () => {
    content.classList.remove('page-enter'); void content.offsetWidth; content.classList.add('page-enter');
    content.querySelectorAll('[data-count]').forEach(countUp);
    content.querySelectorAll('article.card').forEach((card, i) => {
      if (reduced || !io) return;
      card.classList.add('reveal'); card.style.transitionDelay = Math.min(i * 60, 360) + 'ms';
      io.observe(card);
    });
  };
  if (content) new MutationObserver(muts => { if (muts.some(m => m.addedNodes.length)) enhance(); }).observe(content, { childList: true });

  /* ---------- ⌘K command palette ---------- */
  const back = document.createElement('div');
  back.className = 'palette-back';
  back.innerHTML = '<div class="palette" role="dialog" aria-label="Command palette"><input id="paletteInput" placeholder="Search projects and actions…" autocomplete="off"><ul id="paletteList" role="listbox"></ul><div class="pfoot"><span><kbd>↑</kbd> <kbd>↓</kbd> navigate</span><span><kbd>↵</kbd> open</span><span><kbd>esc</kbd> close</span></div></div>';
  document.body.appendChild(back);
  let items = [], sel = 0;
  const commands = () => {
    const base = [
      { icon: '＋', label: 'Add a project', hint: 'N', run: () => openUpload() },
      { icon: '⌂', label: 'Go to overview', run: () => nav('overview') },
      { icon: '▧', label: 'Go to my projects', run: () => nav('projects') },
      { icon: '◷', label: 'Go to publish history', run: () => nav('activity') },
      { icon: '⌘', label: 'Open quick guide', run: () => nav('guide') },
      { icon: '↗', label: 'Open my public portfolio', run: () => { const a = $('profileLink'); if (a?.href) window.open(a.href, '_blank', 'noopener'); } },
    ];
    const list = (typeof projects !== 'undefined' ? projects : []).flatMap(p => [
      { icon: '◆', label: p.name, hint: (p.analysis?.framework || '') , run: () => openProject(p.id) },
      { icon: '🐙', label: 'Publish ' + p.name + ' to GitHub', run: () => openPublish(p.id) },
    ]);
    return base.concat(list);
  };
  const nav = page => { document.querySelectorAll('[data-page]').forEach(b => b.classList.toggle('active', b.dataset.page === page)); setPage(page); };
  const draw = () => {
    const q = $('paletteInput').value.trim().toLowerCase();
    items = commands().filter(c => !q || (c.label + ' ' + (c.hint || '')).toLowerCase().includes(q)).slice(0, 12);
    sel = Math.min(sel, Math.max(0, items.length - 1));
    $('paletteList').innerHTML = items.length ? items.map((c, i) => `<li role="option" data-i="${i}" class="${i === sel ? 'sel' : ''}"><span class="pi">${c.icon}</span>${esc(c.label)}${c.hint ? `<small>${esc(c.hint)}</small>` : ''}</li>`).join('')
      : '<li style="color:var(--dim)">No matches</li>';
  };
  const openPalette = () => {
    if ($('app').classList.contains('hidden')) return;
    back.classList.add('open'); $('paletteInput').value = ''; sel = 0; draw(); $('paletteInput').focus();
  };
  const closePalette = () => back.classList.remove('open');
  const runSel = () => { const c = items[sel]; closePalette(); if (c) c.run(); };
  window.openPalette = openPalette;
  $('paletteInput').addEventListener('input', () => { sel = 0; draw(); });
  $('paletteInput').addEventListener('keydown', e => {
    if (e.key === 'ArrowDown') { sel = Math.min(sel + 1, items.length - 1); draw(); e.preventDefault(); }
    else if (e.key === 'ArrowUp') { sel = Math.max(sel - 1, 0); draw(); e.preventDefault(); }
    else if (e.key === 'Enter') { runSel(); e.preventDefault(); }
    else if (e.key === 'Escape') closePalette();
  });
  $('paletteList').addEventListener('click', e => { const li = e.target.closest('li[data-i]'); if (li) { sel = Number(li.dataset.i); runSel(); } });
  back.addEventListener('click', e => { if (e.target === back) closePalette(); });
  document.addEventListener('keydown', e => {
    const typing = /INPUT|TEXTAREA|SELECT/.test(document.activeElement?.tagName) || document.activeElement?.isContentEditable;
    if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === 'k') { e.preventDefault(); back.classList.contains('open') ? closePalette() : openPalette(); }
    else if (!typing && !e.metaKey && !e.ctrlKey && !e.altKey && !$('app').classList.contains('hidden') && !$('modalBack').classList.contains('open')) {
      if (e.key === 'n') { e.preventDefault(); openUpload(); }
      else if (e.key === '/') { e.preventDefault(); nav('projects'); setTimeout(() => $('projectSearch')?.focus(), 30); }
    }
  });

  /* ---------- Drop a ZIP anywhere ---------- */
  const drop = document.createElement('div');
  drop.className = 'drop-overlay';
  drop.innerHTML = '<div><span class="cloud">⇣</span><b>Drop to launch</b><span>Release your .zip to analyze it</span></div>';
  document.body.appendChild(drop);
  let depth = 0;
  const hasFiles = e => [...(e.dataTransfer?.types || [])].includes('Files');
  window.addEventListener('dragenter', e => { if (!hasFiles(e) || $('app').classList.contains('hidden')) return; depth++; drop.classList.add('open'); });
  window.addEventListener('dragleave', () => { if (--depth <= 0) { depth = 0; drop.classList.remove('open'); } });
  window.addEventListener('dragover', e => { if (hasFiles(e)) e.preventDefault(); });
  window.addEventListener('drop', e => {
    if (!hasFiles(e)) return;
    e.preventDefault(); depth = 0; drop.classList.remove('open');
    if ($('app').classList.contains('hidden')) return;
    const file = [...e.dataTransfer.files].find(f => /\.zip$/i.test(f.name));
    if (!file) { toast('Drop a .zip file to add a project.', true); return; }
    if (!$('uploadForm')) openUpload();
    const input = $('zipFile'), dt = new DataTransfer();
    dt.items.add(file); input.files = dt.files;
    $('fileLabel').textContent = file.name;
    const form = $('uploadForm');
    if (form.elements.name && !form.elements.name.value) form.elements.name.placeholder = file.name.replace(/\.zip$/i, '').replace(/[_-]+/g, ' ');
  });

  /* ---------- Publish launch sequence ---------- */
  const burst = (x, y) => {
    if (reduced) return;
    const colors = ['#ff5b1f', '#ff8a4c', '#ffd2b8', '#3ddc84', '#ffffff'];
    for (let i = 0; i < 46; i++) {
      const b = document.createElement('i');
      b.className = 'burst';
      const a = Math.random() * Math.PI * 2, d = 80 + Math.random() * 220;
      b.style.left = x + 'px'; b.style.top = y + 'px';
      b.style.background = colors[i % colors.length];
      b.style.setProperty('--bx', Math.cos(a) * d + 'px'); b.style.setProperty('--by', Math.sin(a) * d - 60 + 'px');
      b.style.setProperty('--br', (Math.random() * 720 - 360) + 'deg');
      document.body.appendChild(b); setTimeout(() => b.remove(), 1000);
    }
  };
  window.launchSequence = async (jobId, project, isPublic) => {
    const staticSite = !!project?.analysis?.staticSite;
    const stages = ['Packing files and skipping secrets', 'Creating the GitHub repository', 'Uploading files and committing',
      staticSite && isPublic ? 'Turning on GitHub Pages' : 'Adding deploy configuration', 'Finishing launch'];
    const modalEl = $('modal');
    modalEl.innerHTML = `<div class="eyebrow">Launch sequence</div><h2 style="margin-top:6px">Launching ${esc(project?.name || 'project')}</h2><p>You can close this window — the launch keeps running and appears in Publish history.</p><ol class="seq" id="seq">${stages.map(s => `<li><i></i>${esc(s)}</li>`).join('')}</ol><div id="seqResult"></div><div class="modal-actions"><button class="btn secondary" onclick="closeModal()">Close</button></div>`;
    $('modalBack').classList.add('open');
    const lis = [...modalEl.querySelectorAll('#seq li')];
    let cur = 0;
    const mark = n => lis.forEach((li, i) => li.className = i < n ? 'done' : i === n ? 'active' : '');
    mark(0);
    // Stages advance on a timer as an indication only; the real outcome comes from the job status.
    const timer = setInterval(() => { if (cur < lis.length - 2) mark(++cur); }, 1100);
    for (let i = 0; i < 160; i++) {
      await new Promise(r => setTimeout(r, 1500));
      let job; try { job = await api('/publishing-jobs/' + jobId); } catch (e) { break; }
      if (job.status === 'RUNNING') continue;
      clearInterval(timer);
      await loadProjects();
      const updated = projects.find(x => x.id === job.projectId);
      if (updated && typeof chosen !== 'undefined' && chosen?.id === updated.id) { chosen = updated; renderDetail(updated); }
      const res = document.getElementById('seqResult');
      if (job.status === 'SUCCEEDED') {
        mark(lis.length);
        if (res) res.innerHTML = `<div class="launch-result"><b style="font-family:var(--display);font-size:17px">🚀 ${job.deploymentUrl ? 'Launched and live' : 'Published to GitHub'}</b>${job.deploymentUrl ? `<div style="margin-top:8px"><a href="${esc(job.deploymentUrl)}" target="_blank" rel="noopener">${esc(job.deploymentUrl)}</a></div><div class="project-meta">GitHub Pages can take a minute to serve the first build.</div>` : ''}<div style="margin-top:8px"><a href="${esc(job.repositoryUrl)}" target="_blank" rel="noopener">${esc(job.repositoryUrl)}</a></div>${job.note ? `<div class="project-meta" style="margin-top:8px">${esc(job.note)}</div>` : ''}</div>`;
        if ($('modalBack').classList.contains('open')) { const r = modalEl.getBoundingClientRect(); burst(r.left + r.width / 2, r.top + 120); }
        else toast(job.deploymentUrl ? '🚀 Live at ' + job.deploymentUrl : 'Published: ' + job.repositoryUrl);
      } else {
        lis.forEach((li, i) => { if (i === cur) li.className = 'fail'; });
        if (res) res.innerHTML = `<div class="note" style="margin-top:16px;border-color:#ff4d5e40;color:#ffb3ba">${esc(job.errorMessage || 'Publishing failed.')}</div>`;
        if (!$('modalBack').classList.contains('open')) toast(job.errorMessage || 'Publishing failed.', true);
      }
      return;
    }
    clearInterval(timer);
    toast('The launch is taking longer than expected. Check Publish history.');
  };
})();
