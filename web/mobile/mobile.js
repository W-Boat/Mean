(() => {
  'use strict';

  const $ = selector => document.querySelector(selector);
  const pages = { home: '纸面工具', chat: '回答', library: '文稿', tasks: '任务', settings: '设置', context: '上下文' };
  const answerPage = route => route === 'chat' || route === 'home';
  const draft = $('#draft');
  const search = $('#search');
  const ask = $('[data-action="ask"]');
  const stop = $('[data-action="stop"]');
  const accept = $('[data-action="accept"]');
  const conversation = $('#conversation');
  const switches = document.querySelectorAll('[role="switch"]');
  const ranges = document.querySelectorAll('input[type="range"]');
  let port;
  let state;
  let sentQuestion;
  let composing = false;
  let restoredDraft = false;
  let restoredSearch = false;
  let lastReply;
  let lastDraft;
  let scrollTimer;
  const positions = new Map();
  const short = matchMedia('(max-height: 235px), (max-height: 15em)');
  const tiny = matchMedia('(max-height: 112px)');

  function surface() {
    if (tiny.matches) return document.body;
    if (!answerPage(state.route)) return $(`[data-page="${state.route}"]`);
    return short.matches ? $('[data-page="chat"]') : conversation;
  }

  function savePosition() {
    clearTimeout(scrollTimer);
    if (!state || state.listStatus === 'loading') return;
    const y = Math.max(0, Math.round(surface().scrollTop));
    positions.set(state.route, y);
    send('position', y);
  }

  document.addEventListener('scroll', event => {
    if (!state || event.target !== surface()) return;
    clearTimeout(scrollTimer);
    scrollTimer = setTimeout(savePosition, 120);
  }, true);

  function fitViewport() {
    if (!state || !answerPage(state.route)) return;
    const y = positions.get(state.route);
    if (y !== undefined) surface().scrollTop = y;
    updateComposer();
  }
  short.addEventListener('change', fitViewport);
  tiny.addEventListener('change', fitViewport);

  function send(action, value = '') {
    if (!port || !state) return;
    port.postMessage(JSON.stringify({ action, value: String(value), paperId: state.paperId }));
  }

  function text(selector, value) {
    const element = $(selector);
    if (element.textContent !== value) element.textContent = value;
  }

  function navigate(route, first) {
    clearTimeout(scrollTimer);
    document.body.dataset.route = route;
    $('#more').hidden = route !== 'chat';
    $('#back').hidden = route === 'chat';
    const toAnswer = route === 'context' || route === 'home';
    $('#back').dataset.value = toAnswer ? 'chat' : 'home';
    $('#back').setAttribute('aria-label', toAnswer ? '返回回答' : '返回工具');
    text('#title', pages[route]);
    for (const page of document.querySelectorAll('[data-page]')) {
      page.hidden = page.dataset.page !== route && !(route === 'home' && page.dataset.page === 'chat');
    }
    if (!first && document.activeElement !== draft) $('#title').focus({ preventScroll: true });
  }

  function renderList(selector, items, action, current) {
    const list = $(selector);
    const fragment = document.createDocumentFragment();
    for (const item of items) {
      const row = document.createElement('button');
      row.className = 'row next';
      row.dataset.action = action;
      row.dataset.value = item.id;
      if (current === item.id) row.setAttribute('aria-current', 'true');
      const label = document.createElement('span');
      label.className = 'stack';
      label.dir = 'auto';
      label.textContent = item.title || (action === 'load' ? '无标题文稿' : '未命名');
      if (item.detail) {
        const detail = document.createElement('small');
        detail.textContent = item.detail;
        label.append(detail);
      }
      row.append(label);
      fragment.append(row);
    }
    list.replaceChildren(fragment);
  }

  function filterLibrary() {
    const status = state.listStatus;
    $('[data-page="library"] [data-action="reload"]').hidden = status !== 'error';
    if (status === 'error' || status === 'loading') {
      text('#results', status === 'error' ? '无法读取文稿，请重试。' : '正在读取文稿…');
      $('#recent').replaceChildren();
      return;
    }
    const query = search.value.trim().toLocaleLowerCase();
    const items = state.recent.filter(item =>
      !query || `${item.title} ${item.detail}`.toLocaleLowerCase().includes(query));
    text('#results', query ? (items.length ? `找到 ${items.length} 篇` : '最近文稿中没有匹配项') :
      (items.length ? '最近文稿' : '暂无最近文稿'));
    renderList('#recent', items, 'load', state.paperId);
  }

  function updateComposer() {
    ask.disabled = composing || Boolean(state.mismatch) || !draft.value.trim() || sentQuestion !== undefined || Boolean(state.reply?.streaming);
    draft.rows = 1;
    // A short panel still leaves room for the answer and the send control.
    if (draft.clientHeight && draft.scrollHeight > draft.clientHeight + 1) {
      draft.rows = Math.min(4, Math.ceil((draft.scrollHeight - 24) / parseFloat(getComputedStyle(draft).lineHeight)));
    }
  }

  function submit() {
    if (ask.disabled || composing || sentQuestion !== undefined || !answerPage(state.route)) return;
    syncDraft();
    sentQuestion = draft.value;
    ask.disabled = true;
    send('ask', sentQuestion);
  }

  function renderChat(previous) {
    const reply = state.reply;
    const changed = lastReply !== reply?.id;
    const scroller = surface();
    const stayAtEnd = !changed && previous?.reply?.streaming && !short.matches &&
      scroller.scrollHeight - scroller.clientHeight - scroller.scrollTop < 32;
    if (changed) {
      lastReply = reply?.id;
      positions.delete('home');
      positions.delete('chat');
      scroller.scrollTop = 0;
      $('#history').open = false;
    }
    const notices = [];
    if (state.hide) notices.push('回答已隐藏，可在设置中恢复显示。');
    if (state.offline) notices.push('完全离线，仍可安排本地提醒。');
    if (state.quiet) notices.push('独处中，发送前会请你确认。');
    if (state.mismatch) notices.push('这段追问属于另一条回答。请回到原回答，或改为新问。');
    if (!notices.length && !reply && state.alias && state.route === 'chat') notices.push(`也可以在纸上输入 ${state.alias} 提问。`);
    text('#chat-note', notices.join(''));
    text('#file-count', state.files ? String(state.files) : '');
    $('#reply').hidden = !reply;
    text('#question', reply?.question || '');
    text('#answer', reply?.text || '');
    text('#error', reply?.error || '');
    const labels = [];
    if (reply?.streaming) labels.push('正在回答…');
    else if (reply && !reply.text && !reply.error) labels.push('暂无回答');
    else if (previous?.reply?.streaming && !changed && !reply?.error) labels.push('回答结束');
    if (reply?.stale) labels.push('基于修改前的原文');
    if (reply?.accepted) labels.push('已写进正文');
    text('#status', labels.join(' · '));
    accept.hidden = !reply?.text?.trim() || reply.selection || reply.streaming || reply.accepted || reply.stale || Boolean(reply.error);
    text('[data-action="advancedReply"]', reply?.selection ? '查看原句与改写' : reply?.error ? '查看详情与重试' : '更多操作');
    ask.hidden = Boolean(reply?.streaming);
    stop.hidden = !ask.hidden;
    const follow = state.follow ?? Boolean(reply && state.contextHistory && !state.quiet);
    const target = $('[data-action="target"]');
    target.hidden = !state.canFollow && !state.mismatch;
    target.dataset.value = state.mismatch || follow ? '' : reply?.id || '';
    target.textContent = state.mismatch ? '改为新问' : follow ? '追问' : '新问';
    target.setAttribute('aria-label', state.mismatch ? '改为新问' : follow ? '正在追问，点按改为新问题' : '正在新问，点按追问这次回答');
    draft.placeholder = follow ? '继续追问…' : '写给伙伴…';
    ask.disabled = composing || Boolean(state.mismatch) || !draft.value.trim() || sentQuestion !== undefined || ask.hidden;
    if (stayAtEnd) scroller.scrollTop = scroller.scrollHeight;
  }

  function renderSettings() {
    for (const element of switches) {
      if (element.closest('section').hidden) continue;
      element.setAttribute('aria-checked', String(Boolean(state[element.dataset.action])));
    }
    if (state.route === 'context') {
      const limited = state.limited || state.quiet;
      const linked = state.linked !== false;
      text('#sources', !state.hasReply ? '暂无可查看的回答' : state.sourceCount ? `本轮记录了 ${state.sourceCount} 条来源` : '本轮没有标注来源');
      text('#context-note', limited ? '本稿受保护，不附加正文、讨论或资料。' : '只影响下一次提问，默认范围不变。');
      text('#book-note', linked ? '' : '本稿尚未关联作品');
      for (const element of document.querySelectorAll('[data-page="context"] [role="switch"]')) {
        element.disabled = Boolean(limited || (!linked && element.dataset.action === 'contextBook'));
        if (element.disabled) element.setAttribute('aria-checked', 'false');
      }
      $('[data-action="resetScope"]').hidden = limited || !state.customScope;
      return;
    }
    $('[data-action="breathing"]').disabled = !state.motion;
    $('[data-action="offline"]').disabled = Boolean(state.offline);
    text('#offline-note', state.offline ? '要恢复联网，请打开「开始与权限」' : '暂停联网回答与网络任务');
    $('[data-action="theme"]').value = String(state.theme);
    for (const range of ranges) {
      if (range.matches(':active')) continue;
      const value = Math.round(state[range.id] * 100) / 100;
      range.value = value;
      range.nextElementSibling.value = String(value);
    }
  }

  function receive(event) {
    if (typeof event.data !== 'string') return;
    let next;
    try { next = JSON.parse(event.data); } catch { return; }
    if (next?.ack === 'ask' && sentQuestion !== undefined) {
      // A later keystroke belongs to the next question, even if the host was slow.
      if (!composing && draft.value === sentQuestion) draft.value = lastDraft = '';
      sentQuestion = undefined;
      updateComposer();
      return;
    }
    if (next?.retry === 'ask') {
      sentQuestion = undefined;
      updateComposer();
      return;
    }
    if (typeof next?.paperId !== 'string' || !Number.isSafeInteger(next.command) ||
        !Object.prototype.hasOwnProperty.call(pages, next.route) ||
        ![next.recent, next.tasks, next.replies].every(Array.isArray)) return;
    const previous = state;
    if (previous && previous.paperId === next.paperId && next.command < previous.command) return;
    state = next;
    const newPaper = previous?.paperId !== state.paperId;
    const navigated = newPaper || previous?.command !== state.command || previous.route !== state.route;
    document.documentElement.classList.toggle('dark', Boolean(state.dark));
    document.documentElement.dataset.theme = String(state.theme);
    document.documentElement.classList.toggle('still', !state.motion);
    document.documentElement.style.setProperty('--size', `${Math.min(28, Math.max(14, Number(state.font) || 18)) / 16}rem`);
    document.documentElement.style.setProperty('--leading', String(Math.min(2.2, Math.max(1.3, Number(state.spacing) || 1.75))));
    document.body.hidden = false;
    if (newPaper) {
      draft.value = lastDraft = '';
      restoredDraft = restoredSearch = composing = false;
      lastReply = undefined;
      sentQuestion = undefined;
      search.value = '';
      positions.clear();
      $('#history').open = false;
    }
    if (!restoredDraft && answerPage(state.route)) {
      draft.value = lastDraft = (state.draft || '').slice(0, draft.maxLength);
      restoredDraft = true;
    }
    if (!restoredSearch && state.route === 'library') {
      search.value = (state.search || '').slice(0, search.maxLength);
      restoredSearch = true;
    }
    if (navigated) navigate(state.route, !previous);
    text('#sheet', state.route === 'home' ? [state.paperTitle || '当前文稿', `${state.paperLength || 0} 字`].join(' · ') : '');
    const listChanged = navigated || previous?.listStatus !== state.listStatus;
    if (state.route === 'library' && (listChanged || JSON.stringify(previous.recent) !== JSON.stringify(state.recent))) filterLibrary();
    if (state.route === 'tasks' && (listChanged || JSON.stringify(previous.tasks) !== JSON.stringify(state.tasks))) {
      $('#empty-tasks').hidden = state.tasks.length > 0;
      text('#empty-tasks', state.listStatus === 'loading' ? '正在读取任务…' : state.listStatus === 'error' ? '无法读取任务，请重试。' : '暂无任务');
      $('[data-page="tasks"] [data-action="reload"]').hidden = state.listStatus !== 'error';
      renderList('#tasks', state.tasks, 'task');
    }
    if (state.route !== 'library' && previous?.route === 'library') $('#recent').replaceChildren();
    if (state.route !== 'tasks' && previous?.route === 'tasks') $('#tasks').replaceChildren();
    if (newPaper || previous.reply?.id !== state.reply?.id || JSON.stringify(previous.replies) !== JSON.stringify(state.replies)) {
      $('#history').hidden = state.replies.length === 0 || (state.replies.length === 1 && Boolean(state.reply));
      renderList('#replies', state.replies, 'reply', state.reply?.id);
    }
    if (answerPage(state.route)) renderChat(previous);
    else {
      for (const selector of ['#answer', '#question', '#error', '#status']) text(selector, '');
      $('#replies').replaceChildren();
    }
    const route = document.body.dataset.route;
    if (route === 'settings' || route === 'context') renderSettings();
    if (newPaper || navigated) updateComposer();
    if (listChanged && state.listStatus !== 'loading') {
      surface().scrollTop = positions.get(route) ?? (state.position || 0);
    }
    if (!previous) send('ready');
    if (state.focusChat && answerPage(route) && (navigated || !previous?.focusChat)) {
      draft.focus();
      if (document.activeElement === draft) send('focused');
    }
  }

  document.addEventListener('click', event => {
    const button = event.target.closest('button[data-action]');
    if (!button || button.disabled || !state || button.closest('[hidden]')) return;
    const { action, value } = button.dataset;
    if (action !== 'ask') savePosition();
    if (action === 'ask') submit();
    else if (action === 'stop' || action === 'accept') send(action, state.reply.id);
    else if (button.getAttribute('role') === 'switch') {
      if (action !== 'offline' || !state.offline) send(action, state[action] ? 'off' : 'on');
    } else {
      if (action === 'reply') $('#history').open = false;
      send(action, value);
    }
  });
  function syncDraft() {
    if (composing || !state || !answerPage(state.route) || draft.value === lastDraft) return;
    lastDraft = draft.value;
    send('draft', lastDraft);
  }
  draft.addEventListener('compositionstart', () => { composing = true; ask.disabled = true; });
  draft.addEventListener('compositionend', () => {
    composing = false;
    updateComposer();
    syncDraft();
  });
  draft.addEventListener('input', event => {
    updateComposer();
    if (!event.isComposing) syncDraft();
  });
  draft.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.isComposing && !composing && event.keyCode !== 229 && !event.repeat && (event.ctrlKey || event.metaKey)) {
      event.preventDefault();
      submit();
    }
  });
  function query() {
    if (state?.route !== 'library') return;
    filterLibrary();
    send('search', search.value);
  }
  search.addEventListener('input', event => { if (!event.isComposing) query(); });
  search.addEventListener('compositionend', query);
  for (const range of ranges) {
    range.addEventListener('input', () => { range.nextElementSibling.value = range.value; });
    range.addEventListener('change', () => send(range.id, range.value));
  }
  $('[data-action="theme"]').addEventListener('change', event => send('theme', event.target.value));

  // Android's native postWebMessage may have an opaque sender origin. The host
  // pins the target origin, and only this top-level document may take the port.
  function bind(event) {
    if (window.top !== window || location.origin !== 'https://mean.invalid' ||
        event.data !== 'mean:bind' || event.ports.length !== 1 || port) return;
    window.removeEventListener('message', bind);
    port = event.ports[0];
    port.onmessage = receive;
  }
  window.addEventListener('message', bind);
})();
