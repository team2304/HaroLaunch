'use strict';
// Helpers without any page state, used by app.js and portfolio.js and tested in src/test/js.

function esc(value) {
  return String(value ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
}

function plural(n, word, many = word + 's') {
  return `${n} ${n === 1 ? word : many}`;
}

function timeAgo(iso) {
  const seconds = Math.round((Date.now() - new Date(iso).getTime()) / 1000);
  const units = [['year', 31536000], ['month', 2592000], ['day', 86400], ['hour', 3600], ['minute', 60]];
  for (const [unit, size] of units) {
    const n = Math.floor(seconds / size);
    if (n >= 1) return `${plural(n, unit)} ago`;
  }
  return 'just now';
}

function shortUrl(url) {
  return String(url || '').replace(/^https?:\/\//, '').replace(/\/$/, '');
}

function slugify(name) {
  return String(name).toLowerCase().replace(/[^a-z0-9._-]+/g, '-').slice(0, 100).replace(/^[-.]+|[-.]+$/g, '') || 'project';
}

// Project identity: a stable colour per name, initials and language colours.
function hue(text) {
  let h = 0;
  for (const ch of String(text)) h = (h * 31 + ch.charCodeAt(0)) % 360;
  return h;
}

function initials(name) {
  const words = String(name).replace(/[-_.]/g, ' ').split(/\s+/).filter(Boolean);
  return (words.length > 1 ? words[0][0] + words[1][0] : String(name).slice(0, 2)).toUpperCase();
}

const LANGUAGE_COLORS = {
  java: '#b07219', javascript: '#f1e05a', typescript: '#3178c6', python: '#3572A5', html: '#e34c26',
  css: '#663399', go: '#00ADD8', kotlin: '#A97BFF', php: '#4F5D95', ruby: '#701516', rust: '#dea584',
  'c#': '#178600', dart: '#00B4AB', swift: '#F05138',
};

function languageColor(name) {
  return LANGUAGE_COLORS[name.toLowerCase()] || '#8c959f';
}

function known(value) {
  return !!value && !/^(unknown|none)$/i.test(value);
}

// Leaves out descriptions such as "Static website" or "Python web application".
function isTool(value) {
  return known(value) && !/website|application|project/i.test(value);
}

// "Kotlin/Java (Android)" becomes ["Kotlin", "Java"].
function languages(text) {
  return String(text || '').split('/').map((l) => l.replace(/\(.*?\)/g, '').trim()).filter(known);
}

// Code and links are set aside while the rest is formatted, so that nothing inside them changes.
function renderInline(text) {
  const kept = [];
  const keep = (html) => `\u0000${kept.push(html) - 1}\u0000`;
  const link = (all, label, url) => (/^https?:\/\//.test(url) ? keep(`<a href="${url}" target="_blank" rel="noopener">${label}</a>`) : label);
  let html = text.replaceAll('\u0000', '')
    .replace(/`([^`]+)`/g, (all, code) => keep(`<code>${code}</code>`))
    .replace(/!\[([^[\]]*)\]\(([^()\s]+)\)(?=\]\()/g, '$1') // a badge inside a link
    .replace(/!?\[([^[\]]+)\]\(([^()\s]+)\)/g, link)
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
  // A link's label can hold code, so the last one set aside is put back first.
  for (let i = kept.length - 1; i >= 0; i--) html = html.replace(`\u0000${i}\u0000`, () => kept[i]);
  return html;
}

// Minimal Markdown renderer for README previews. Input is escaped first, and every turn of the loop uses up a line.
function renderMarkdown(source) {
  const lines = esc(source).split(/\r\n|\r|\n/);
  const html = [];
  const fence = /^\s*(```|~~~)/;
  const bullet = /^\s*[-*+] +/, number = /^\s*\d+[.)] +/, quote = /^&gt; ?/;
  const heading = /^(#{1,6}) +(.+)$/, rule = /^\s*(-{3,}|\*{3,}|_{3,})\s*$/;
  const block = (line) => !line.trim() || [fence, rule, bullet, number, quote, heading].some((kind) => kind.test(line)) || line.startsWith('|');
  let i = 0;
  const take = (kind) => {
    const taken = [];
    while (i < lines.length && kind.test(lines[i]) && !rule.test(lines[i])) taken.push(renderInline(lines[i++].replace(kind, '')));
    return taken;
  };
  while (i < lines.length) {
    const line = lines[i];
    const title = heading.exec(line);
    if (!line.trim()) {
      i++;
    } else if (fence.test(line)) {
      const mark = fence.exec(line)[1];
      const code = [];
      for (i++; i < lines.length && !lines[i].trim().startsWith(mark); i++) code.push(lines[i]);
      i++;
      html.push(`<pre><code>${code.join('\n')}</code></pre>`);
    } else if (title) {
      html.push(`<h${title[1].length}>${renderInline(title[2])}</h${title[1].length}>`);
      i++;
    } else if (rule.test(line)) {
      html.push('<hr>');
      i++;
    } else if (bullet.test(line)) {
      html.push(`<ul>${take(bullet).map((item) => `<li>${item}</li>`).join('')}</ul>`);
    } else if (number.test(line)) {
      html.push(`<ol>${take(number).map((item) => `<li>${item}</li>`).join('')}</ol>`);
    } else if (quote.test(line)) {
      html.push(`<blockquote>${take(quote).join(' ')}</blockquote>`);
    } else if (line.startsWith('|')) {
      const rows = [];
      for (; i < lines.length && lines[i].startsWith('|'); i++) {
        const cells = lines[i].replace(/\|\s*$/, '').split('|').slice(1).map((c) => c.trim());
        if (cells.length && (cells.every((c) => /^:?-+:?$/.test(c)) || cells.every((c) => !c))) continue; // the line below the titles, or no titles
        rows.push(`<tr>${cells.map((c) => `<td>${renderInline(c)}</td>`).join('')}</tr>`);
      }
      html.push(`<table>${rows.join('')}</table>`);
    } else {
      const text = [line];
      for (i++; i < lines.length && !block(lines[i]); i++) text.push(lines[i]);
      html.push(`<p>${renderInline(text.join(' '))}</p>`);
    }
  }
  return html.join('\n');
}

if (typeof module !== 'undefined') {
  module.exports = { esc, plural, timeAgo, shortUrl, slugify, hue, initials, languageColor, known, isTool, languages, renderMarkdown };
}
