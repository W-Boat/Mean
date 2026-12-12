(() => {
  'use strict';

  const $ = selector => document.querySelector(selector);
  const pages = { home: '纸面工具', chat: '提问', library: '文稿', tasks: '任务', settings: '设置', context: '上下文' };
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

  function send(action, value = '') {
    if (!port || !state) return;
    port.postMessage(JSON.stringify({ action, value: String(value), paperId: state.paperId }));
  }

  function text(selector, value) {
    const element = $(selector);
    if (element.textContent !== value) element.textContent = value;
  }

  function navigate(route, first) {
    if (!Object.prototype.hasOwnProperty.call(pages, route)) route = 'home';
    const home = route === 'home';
    document.body.dataset.route = route;
    $('#paper-name').hidden = $('#settings').hidden = !home;
    $('#back').hidden = home;
    $('#back').dataset.value = route === 'context' ? 'chat' : 'home';
    $('#back').setAttribute('aria-label', route === 'context' ? '返回提问' : '返回首页');
    $('#title').hidden = home;
    text('#title', pages[route]);
    for (const page of document.querySelectorAll('[data-page]')) {
      page.hidden = page.dataset.page !== route;
    }
    if (!first) (home ? $('#open-chat') : $('#title')).focus({ preventScroll: true });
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
    const query = search.value.trim().toLocaleLowerCase();
    const items = state.recent.filter(item =>
      !query || `${item.title} ${item.detail}`.toLocaleLowerCase().includes(query));
    text('#results', query ? (items.length ? `找到 ${items.length} 篇` : '最近文稿中没有匹配项') :
      (items.length ? '最近文稿' : '暂无最近文稿'));
    renderList('#recent', items, 'load', state.paperId);
  }

  function updateComposer() {
    ask.disabled = !draft.value.trim() || sentQuestion !== undefined || Boolean(state.reply?.streaming);
    draft.rows = 1;
    // A short panel still leaves room for the answer and the send control.
    if (draft.clientHeight && draft.scrollHeight > draft.clientHeight + 1) {
      draft.rows = Math.min(4, Math.ceil(draft.scrollHeight / draft.clientHeight));
    }
  }

  function submit() {
    if (ask.disabled) return;
    sentQuestion = draft.value;
    ask.disabled = true;
    send('ask', sentQuestion);
  }

  function renderChat(previous) {
    const reply = state.reply;
    const changed = previous?.reply?.id !== reply?.id;
    const follow = !changed && previous?.reply?.streaming &&
      conversation.scrollHeight - conversation.clientHeight - conversation.scrollTop < 32;
    if (changed) {
      conversation.scrollTop = 0;
      $('#history').open = false;
    }
    const notice = state.offline ? '完全离线。仍可安排本地提醒。' :
      state.quiet ? '独写中，自动回应和学习已暂停。' : '';
    const hint = state.alias ? `也可以在纸上输入 ${state.alias} 提问。` : '在这里提问，回答会留在本稿中。';
    text('#chat-note', notice || (state.hide ? '回答已隐藏，可在设置中恢复显示。' : reply ? '' : hint));
    text('#context-note', state.quiet ? '独写中，提问不会附上附近正文、讨论、作品或附件。' :
      notice || '按需选取片段。更改范围只影响之后的提问。');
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
    if (reply?.accepted) labels.push('已融入正文');
    text('#status', labels.join(' · '));
    accept.hidden = !reply?.text?.trim() || reply.streaming || reply.accepted || reply.stale || Boolean(reply.error);
    ask.hidden = Boolean(reply?.streaming);
    stop.hidden = !ask.hidden;
    draft.placeholder = reply && state.contextHistory && !state.quiet ? '继续追问…' : '写下问题…';
    ask.disabled = !draft.value.trim() || sentQuestion !== undefined || ask.hidden;
    if (follow) conversation.scrollTop = conversation.scrollHeight;
  }

  function renderSettings() {
    for (const element of switches) {
      element.setAttribute('aria-checked', String(Boolean(state[element.dataset.action])));
    }
    $('[data-action="breathing"]').hidden = !state.motion;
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
    if (next?.ack === 'ask') {
      // A later keystroke belongs to the next question, even if the host was slow.
      if (draft.value === sentQuestion) draft.value = '';
      sentQuestion = undefined;
      updateComposer();
      return;
    }
    if (next?.retry === 'ask') {
      sentQuestion = undefined;
      updateComposer();
      return;
    }
    if (typeof next?.paperId !== 'string' || !Number.isFinite(next.command) ||
        ![next.recent, next.tasks, next.replies].every(Array.isArray)) return;
    const previous = state;
    state = next;
    const newPaper = previous?.paperId !== state.paperId;
    const navigated = previous?.command !== state.command;
    document.documentElement.classList.toggle('dark', Boolean(state.dark));
    document.documentElement.dataset.theme = String(state.theme);
    document.documentElement.classList.toggle('still', !state.motion);
    document.body.hidden = false;
    if (newPaper) {
      draft.value = (state.draft || '').slice(0, draft.maxLength);
      sentQuestion = undefined;
      search.value = '';
    }
    if (navigated) navigate(state.route, !previous);
    text('#chat-label', state.reply ? '查看回答' : '提问');
    text('#preview', state.reply?.text?.slice(0, 120) || state.reply?.error || state.reply?.question?.slice(0, 120) ||
      draft.value.slice(0, 120) || (state.alias ? `在纸上输入 ${state.alias} 也可提问` : '写下问题…'));
    text('#sheet', state.paperTitle || (state.paperLength ? '当前文稿' : '新纸'));
    text('#mode', state.quiet ? '独写' : state.offline ? '完全离线' : '');
    if (newPaper || JSON.stringify(previous.recent) !== JSON.stringify(state.recent)) filterLibrary();
    if (newPaper || JSON.stringify(previous.tasks) !== JSON.stringify(state.tasks)) {
      $('#empty-tasks').hidden = state.tasks.length > 0;
      renderList('#tasks', state.tasks, 'task');
    }
    if (newPaper || previous.reply?.id !== state.reply?.id || JSON.stringify(previous.replies) !== JSON.stringify(state.replies)) {
      $('#history').hidden = state.replies.length === 0 || (state.replies.length === 1 && Boolean(state.reply));
      renderList('#replies', state.replies, 'reply', state.reply?.id);
    }
    renderChat(previous);
    const route = document.body.dataset.route;
    if (route === 'settings' || route === 'context') renderSettings();
    if (newPaper || navigated) updateComposer();
    if (!previous) send('ready');
    if (state.focusChat && route === 'chat' && (navigated || !previous?.focusChat)) {
      draft.focus();
      if (document.activeElement === draft) send('focused');
    }
  }

  document.addEventListener('click', event => {
    const button = event.target.closest('button[data-action]');
    if (!button || button.disabled || !state) return;
    const { action, value } = button.dataset;
    if (action === 'ask') submit();
    else if (action === 'stop' || action === 'accept') send(action, state.reply.id);
    else if (button.getAttribute('role') === 'switch') {
      if (action !== 'offline' || !state.offline) send(action, state[action] ? 'off' : 'on');
    } else {
      if (action === 'reply') $('#history').open = false;
      send(action, value);
    }
  });
  draft.addEventListener('input', () => {
    updateComposer();
    send('draft', draft.value);
  });
  draft.addEventListener('keydown', event => {
    if (event.key === 'Enter' && !event.isComposing && (event.ctrlKey || event.metaKey)) {
      event.preventDefault();
      submit();
    }
  });
  search.addEventListener('input', filterLibrary);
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
