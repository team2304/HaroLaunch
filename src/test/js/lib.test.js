'use strict';
// Run with: node --test "src/test/js/*.test.js"
const { test } = require('node:test');
const assert = require('node:assert/strict');
const { esc, renderMarkdown, languages, initials, hue, shortUrl, slugify, timeAgo, plural } = require('../../main/resources/static/lib.js');

test('headings of every level are rendered', () => {
  assert.equal(renderMarkdown('# A\n#### B\n###### C'), '<h1>A</h1>\n<h4>B</h4>\n<h6>C</h6>');
});

test('lines that only look like Markdown end up as text', () => {
  for (const line of ['#tag', '####### seven', '#', '-', '1.', '>', '`', '**', '|']) {
    const html = renderMarkdown(line);
    assert.ok(html.replace(/<[^>]+>/g, '').length > 0 || /<(hr|blockquote|table)/.test(html), `${line} -> ${html}`);
  }
});

test('any combination of line starts is rendered in finite time', () => {
  const starts = ['#', '####', '#tag', '```', '~~~', '|', '| a |', '|--|', '-', '- a', '* a', '1. a', '> a', '>', '---', '  - b', '    ', '', 'text', '\t#', '\r'];
  for (const a of starts) for (const b of starts) for (const c of starts) renderMarkdown([a, b, c].join('\n'));
});

test('a long README of awkward characters does not block the page', () => {
  for (const piece of ['[', '![', '`', '*', '**', '[a](', '#', '|', '> ', '- ', '<', '[![']) {
    const started = performance.now();
    renderMarkdown(piece.repeat(50000 / piece.length));
    assert.ok(performance.now() - started < 1000, `${piece} took ${Math.round(performance.now() - started)} ms`);
  }
});

test('HTML in a README is shown, not run', () => {
  const html = renderMarkdown('<img src=x onerror=alert(1)>\n\n[x](javascript:alert(1))\n\n[y](https://a.b/"onclick="alert(1))\n\n```\n<script>\n```');
  assert.doesNotMatch(html, /<img|<script|href="javascript|"\s*onclick="/);
});

test('code keeps its characters', () => {
  assert.equal(renderMarkdown('Use `**not bold**` and **bold**'), '<p>Use <code>**not bold**</code> and <strong>bold</strong></p>');
  assert.equal(renderMarkdown('```js\n# no heading\n**x**\n```'), '<pre><code># no heading\n**x**</code></pre>');
});

test('Windows line endings make no difference', () => {
  const text = '# A\n\ntext\nmore\n\n- one\n- two\n\n---\n\n| a | b |\n|:--|--:|\n| 1 | 2 |';
  assert.equal(renderMarkdown(text.replaceAll('\n', '\r\n')), renderMarkdown(text));
});

test('lists, quotes and tables', () => {
  assert.equal(renderMarkdown('1. one\n2. two'), '<ol><li>one</li><li>two</li></ol>');
  assert.equal(renderMarkdown('- one\n* two'), '<ul><li>one</li><li>two</li></ul>');
  assert.equal(renderMarkdown('> quoted\n> text'), '<blockquote>quoted text</blockquote>');
  assert.equal(renderMarkdown('| a | b |\n|:--|--:|\n| 1 | 2 |'), '<table><tr><td>a</td><td>b</td></tr><tr><td>1</td><td>2</td></tr></table>');
});

test('a table without titles has no empty first row', () => {
  assert.equal(renderMarkdown('| | |\n|---|---|\n| Language | Java |'), '<table><tr><td>Language</td><td>Java</td></tr></table>');
});

test('links open the address, images become a link to the picture, relative links keep their text', () => {
  assert.equal(renderMarkdown('[Docs](https://a.b/c?x=1&y=2)'), '<p><a href="https://a.b/c?x=1&amp;y=2" target="_blank" rel="noopener">Docs</a></p>');
  assert.equal(renderMarkdown('![Shot](https://a.b/c.png)'), '<p><a href="https://a.b/c.png" target="_blank" rel="noopener">Shot</a></p>');
  assert.equal(renderMarkdown('[![CI](https://a.b/badge.svg)](https://a.b/ci)'), '<p><a href="https://a.b/ci" target="_blank" rel="noopener">CI</a></p>');
  assert.equal(renderMarkdown('See [the guide](docs/guide.md) ![logo](logo.png)'), '<p>See the guide logo</p>');
});

test('missing text is empty', () => {
  assert.equal(renderMarkdown(undefined), '');
  assert.equal(esc(null), '');
});

test('names become valid repository names', () => {
  assert.equal(slugify('My  Cool App!'), 'my-cool-app');
  assert.equal(slugify('\u9879\u76ee'), 'project');
  assert.equal(slugify('..'), 'project');
  assert.equal(slugify('x'.repeat(120)).length, 100);
});

test('small helpers', () => {
  assert.deepEqual(languages('Kotlin/Java (Android)'), ['Kotlin', 'Java']);
  assert.deepEqual(languages('Unknown'), []);
  assert.equal(initials('Ada Lovelace'), 'AL');
  assert.equal(initials('solo'), 'SO');
  assert.ok(hue('anything') >= 0 && hue('anything') < 360);
  assert.equal(shortUrl('https://a.b/c/'), 'a.b/c');
  assert.equal(plural(1, 'project'), '1 project');
  assert.equal(plural(2, 'publish', 'publishes'), '2 publishes');
  assert.equal(timeAgo(new Date(Date.now() - 3 * 86400e3).toISOString()), '3 days ago');
  assert.equal(timeAgo(new Date(Date.now() + 5000).toISOString()), 'just now');
});
