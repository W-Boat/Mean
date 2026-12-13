(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const chapters = Array.from(document.querySelectorAll('article > section'));
  const links = Array.from(document.querySelectorAll('#contents a'));
  const mast = document.querySelector('.mast');
  const search = document.querySelector('.search');
  const field = $('query');
  const popover = $('hits');
  const results = $('matches');
  const nav = $('contents');
  const example = $('sample-handle');
  const sample = $('sample-tools');
  const caption = $('sample-caption');
  example.hidden = caption.hidden = false;
  example.addEventListener('click', () => {
    sample.hidden = !sample.hidden;
    example.setAttribute('aria-expanded', String(!sample.hidden));
    example.setAttribute('aria-label', sample.hidden ? '展开示例工具' : '收起示例工具');
    caption.textContent = sample.hidden ? '点一下纸张底边的细线' : '从回答卡出发，点卡名查看用法';
  });
  nav.addEventListener('click', event => {
    if (event.target.closest('a')) nav.hidePopover?.();
  });
  const normalize = (value) => value.normalize('NFKC').toLowerCase().replace(/\s+/g, ' ').trim();
  const text = (element) => element.textContent.replace(/\s+/g, ' ').trim();
  const index = chapters.map((chapter) => {
    const title = text(chapter.querySelector('h2'));
    const lines = Array.from(chapter.querySelectorAll('h3,p,li,dt,dd,tr,aside,figcaption,summary'), text);
    const body = normalize(lines.join(' '));
    return {
      chapter, title, lines, body,
      heading: normalize(title),
      keywords: normalize(chapter.dataset.keywords || '').split(' '),
      full: normalize(`${title} ${chapter.dataset.keywords} ${body}`),
    };
  });

  function closeResults() {
    popover.hidden = true;
    $('status').textContent = '';
  }

  function snippet(entry, words) {
    const line = entry.lines.find((part) => words.every((term) => normalize(part).includes(term))) ||
      entry.lines.find((part) => words.some((term) => normalize(part).includes(term))) || entry.lines[0];
    const at = Math.max(0, ...words.map((term) => normalize(line).indexOf(term)));
    const from = Math.max(at - 16, 0);
    return (from ? '…' : '') + line.slice(from, from + 58) + (line.length > from + 58 ? '…' : '');
  }

  function showResults() {
    const query = normalize(field.value);
    if (!query) {
      closeResults();
      return;
    }
    const words = [...new Set(query.split(' '))];
    const score = (entry) => words.reduce((sum, word) => sum +
      (entry.heading.includes(word) ? 5 : entry.keywords.includes(word) ? 3 : entry.body.includes(word) ? 2 : 1), 0);
    const found = index.filter((entry) => words.every((word) => entry.full.includes(word)))
      .sort((a, b) => score(b) - score(a));
    const summary = found.length ? `找到 ${found.length} 节` : '未找到相关章节，请换个词试试。';
    $('status').textContent = summary;
    $('count').textContent = summary;
    results.replaceChildren();
    for (const entry of found) {
      const li = document.createElement('li');
      const link = document.createElement('a');
      link.href = '#' + entry.chapter.id;
      const name = document.createElement('strong');
      const excerpt = document.createElement('span');
      name.textContent = entry.title;
      excerpt.textContent = snippet(entry, words);
      link.append(name, excerpt);
      link.addEventListener('click', () => {
        for (const detail of entry.chapter.querySelectorAll('details')) {
          detail.open = words.some(word => normalize(detail.textContent).includes(word));
        }
        search.hidePopover();
        entry.chapter.focus({ preventScroll: true });
      });
      li.append(link);
      results.append(li);
    }
    popover.hidden = false;
    popover.scrollTop = 0;
  }

  $('find').hidden = false;
  search.addEventListener('toggle', event => {
    if (event.newState === 'closed') { closeResults(); field.value = ''; results.replaceChildren(); }
    else { field.select(); showResults(); }
  });
  field.addEventListener('input', (event) => { if (!event.isComposing) showResults(); });
  field.addEventListener('compositionend', showResults);
  field.addEventListener('focus', showResults);
  field.addEventListener('click', showResults);
  document.addEventListener('keydown', (event) => {
    if (event.isComposing || event.keyCode === 229 || event.altKey || event.ctrlKey || event.metaKey) return;
    if (event.key === '/' && !event.target.closest('input,textarea,[contenteditable]')) {
      event.preventDefault();
      search.showPopover();
      field.focus();
      field.select();
      showResults();
      return;
    }
    if (popover.hidden || !search.contains(event.target)) return;
    if (event.key === 'Enter' && event.target === field) {
      event.preventDefault();
      results.querySelector('a')?.click();
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      const options = [field, ...results.querySelectorAll('a')];
      if (options.length < 2) return;
      event.preventDefault();
      const next = options.indexOf(event.target) + (event.key === 'ArrowDown' ? 1 : -1);
      options[(next + options.length) % options.length].focus();
    }
  });

  // Recompute the reading position after wrapping, fragment jumps and history navigation.
  let active = null;
  let scheduled = false;
  function trackReading() {
    scheduled = false;
    const threshold = mast.getBoundingClientRect().bottom + Math.min(130, innerHeight * .18);
    const bottom = scrollY + innerHeight >= document.documentElement.scrollHeight - 2;
    let chapter = null;
    for (const section of chapters) {
      if (!bottom && section.getBoundingClientRect().top > threshold) break;
      chapter = section;
    }
    const next = chapter && links.find((link) => link.hash === '#' + chapter.id);
    if (next === active) return;
    active?.removeAttribute('aria-current');
    active = next;
    if (!active) return;
    active.setAttribute('aria-current', 'location');
    if (nav.scrollHeight <= nav.clientHeight) return;
    const frame = nav.getBoundingClientRect();
    const item = active.getBoundingClientRect();
    if (item.top < frame.top) nav.scrollTop += item.top - frame.top;
    if (item.bottom > frame.bottom) nav.scrollTop += item.bottom - frame.bottom;
  }
  function scheduleUpdate() {
    if (!scheduled) {
      scheduled = true;
      requestAnimationFrame(trackReading);
    }
  }
  window.addEventListener('scroll', scheduleUpdate, { passive: true });
  window.addEventListener('resize', scheduleUpdate);
  window.addEventListener('pageshow', scheduleUpdate);
  scheduleUpdate();
  $('print').hidden = false;
  $('print').addEventListener('click', () => window.print());
})();
