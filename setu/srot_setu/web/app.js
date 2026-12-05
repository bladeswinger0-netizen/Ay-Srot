// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright © 2026 A² presents.
'use strict';
const $ = id => document.getElementById(id);
const video = $('video'), audio = $('audio'), player = $('player'), stage = $('stage');

// Everything personal stays on this device.
const store = {
  get(key, fallback) {
    try {
      const current = localStorage.getItem('srot.' + key);
      const old = localStorage.getItem('drishya.' + key);
      return JSON.parse(current ?? old) ?? fallback;
    } catch { return fallback; }
  },
  set(key, value) {
    try { localStorage.setItem('srot.' + key, JSON.stringify(value)); } catch { /* private mode */ }
  }
};
let token = location.hash.slice(1);
if (token) { store.set('token', token); history.replaceState(null, '', '/'); }
else token = store.get('token', '');

// Browsing and playback are tracked separately so moving around never interrupts the video.
let current = null, view = 'home', viewRequest = 0, playRequest = 0, retried = false;
let queue = [], related = [], played = [], sleepTimer = 0, idleTimer = 0, savedAt = 0, resumeAt = 0;

async function api(path) {
  const res = await fetch(path, { headers: { Authorization: 'Bearer ' + token } });
  if (res.ok) return res.json();
  if (res.status === 401) throw new Error('Open the private link printed when the service started.');
  const messages = { UNAVAILABLE: 'This video is not available.', BLOCKED: 'The online service refused the request. Try again later.',
                     NETWORK: 'No connection to the online service.' };
  throw new Error(messages[res.headers.get('X-Srot-Error')] || 'Could not load this. The service may need an update.');
}

const clock = s => {
  s = Math.floor(s || 0);
  const m = Math.floor(s / 60), sec = String(s % 60).padStart(2, '0');
  return s >= 3600 ? Math.floor(s / 3600) + ':' + String(m % 60).padStart(2, '0') + ':' + sec : m + ':' + sec;
};
const entry = v => ({ id: v.id, title: v.title, channel: v.channel, duration: v.duration,
  views: Number.isInteger(v.views) && v.views >= 0 ? v.views : null,
  uploadDate: typeof v.uploadDate === 'string' && v.uploadDate ? v.uploadDate.slice(0, 40) : null,
  channelId: typeof v.channelId === 'string' && /^UC[\w-]{22}$/.test(v.channelId) ? v.channelId : null });

// Views and upload date: shown only when the service reported them, never guessed.
const compact = new Intl.NumberFormat(undefined, { notation: 'compact', maximumFractionDigits: 1 });
function viewsText(n) { return Number.isInteger(n) && n >= 0 ? (n === 1 ? '1 view' : compact.format(n) + ' views') : ''; }
function dateText(d) {
  if (typeof d !== 'string' || !d) return '';
  if (!/^\d{4}-\d{2}-\d{2}$/.test(d)) return d;
  const t = new Date(d + 'T00:00:00Z');
  return isNaN(t) ? d : t.toLocaleDateString(undefined, { day: 'numeric', month: 'short', year: 'numeric', timeZone: 'UTC' });
}
const metaLine = (v, withChannel) => [withChannel ? v.channel : '', viewsText(v.views), dateText(v.uploadDate)].filter(Boolean).join(' · ');

function el(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text !== undefined) node.textContent = text;
  return node;
}

function row(title, subtitle, onClick, video_, action) {
  const li = el('li'), button = el('button', 'open'), meta = el('div', 'meta'), words = el('div');
  button.onclick = onClick;
  if (video_) {
    const thumb = el('div', 'thumb'), img = el('img'), seen = store.get('positions', {})[video_.id];
    img.alt = ''; img.loading = 'lazy'; img.src = 'https://i.ytimg.com/vi/' + encodeURIComponent(video_.id) + '/mqdefault.jpg';
    img.onerror = () => img.remove();
    thumb.append(img);
    if (video_.duration) thumb.append(el('span', '', clock(video_.duration)));
    if (seen && video_.duration) { const bar = el('i'); bar.style.width = Math.min(100, seen / video_.duration * 100) + '%'; thumb.append(bar); }
    button.append(thumb);
  }
  words.append(el('strong', '', title), el('small', '', subtitle));
  meta.append(words);
  button.append(meta);
  li.append(button);
  if (action) { const extra = el('button', 'add', action.label); extra.onclick = action.run; li.append(extra); }
  return li;
}

function show(heading, rows, empty) {
  $('heading').textContent = heading;
  $('list').replaceChildren(...rows);
  $('status').textContent = rows.length ? '' : empty;
}
const addToQueue = v => ({ label: '+ Queue', run: e => {
  if (!queue.some(q => q.id === v.id)) queue.push(entry(v));
  e.target.textContent = 'Queued ✓';
} });
const cards = items => items.map(v => row(v.title, metaLine(v, true), () => open(v), v, addToQueue(v)));

function minimise(on) {
  player.classList.toggle('mini', on && !!current);
}

async function search(text, heading) {
  const mine = ++viewRequest;
  minimise(true); mark(''); $('tools').hidden = true; $('settings-panel').hidden = true; scrollTo(0, 0);
  show('', [], 'Searching…');
  const recent = [text, ...store.get('searches', []).filter(s => s !== text)].slice(0, 12);
  store.set('searches', recent); suggestions();
  try {
    const items = await api('/api/search?limit=24&q=' + encodeURIComponent(text));
    if (mine === viewRequest) {
      show(heading || ('Results for ' + text), cards(items), 'Nothing found.');
      if (heading === 'Trending discovery') $('status').textContent = 'Discovery search results — not an official or ranked trending chart.';
    }
  } catch (e) { if (mine === viewRequest) $('status').textContent = e.message; }
}

// Channel pages: a channel's uploads and playlists. Only reachable when the service gave a channel id.
async function openChannel(id, name) {
  const mine = ++viewRequest;
  minimise(true); mark(''); $('tools').hidden = true; $('settings-panel').hidden = true; scrollTo(0, 0);
  show('', [], 'Loading channel…');
  try {
    const page = await api('/api/channel?id=' + encodeURIComponent(id));
    if (mine !== viewRequest) return;
    const rows = [];
    if (page.playlists.length) rows.push(row('Playlists', page.playlists.length + ' on this channel', () => channelPlaylists(page, name)));
    rows.push(...cards(page.videos));
    show('Channel · ' + (page.name || name), rows, 'Nothing to show for this channel.');
  } catch (e) { if (mine === viewRequest) $('status').textContent = e.message; }
}
function channelPlaylists(page, name) {
  ++viewRequest; scrollTo(0, 0);
  show('Playlists · ' + (page.name || name), page.playlists.map(p => row(p.title,
    p.count === null ? 'Playlist' : p.count + ' videos', () => openPlaylist(p))), 'No playlists.');
}
async function openPlaylist(p) {
  const mine = ++viewRequest; scrollTo(0, 0);
  show('', [], 'Loading playlist…');
  try {
    const data = await api('/api/playlist?id=' + encodeURIComponent(p.id));
    if (mine === viewRequest) show('Playlist · ' + p.title, cards(data.videos), 'This playlist is empty.');
  } catch (e) { if (mine === viewRequest) $('status').textContent = e.message; }
}

function suggestions() { $('recent').replaceChildren(...store.get('searches', []).map(s => new Option(s))); }
function mark(name) {
  document.querySelectorAll('nav button').forEach(b => b.dataset.view === name
    ? b.setAttribute('aria-current', 'page') : b.removeAttribute('aria-current'));
}

function go(name) {
  view = name; ++viewRequest; minimise(true); mark(name); scrollTo(0, 0);
  $('tools').hidden = name !== 'history';
  $('settings-panel').hidden = name !== 'settings';
  const seen = store.get('history', []);
  if (name !== 'settings') $('settings-panel').hidden = true;
  if (name === 'home') show(seen.length ? 'Watch again' : 'Welcome to AY+ Srot', cards(seen.slice(0, 12)), 'Search for videos, music, creators or anything you want to watch.');
  if (name === 'trending') search('trending videos India', 'Trending discovery');
  if (name === 'explore') {
    const topics = ['Music', 'Gaming', 'News', 'Sports', 'Education', 'Entertainment',
      'Technology', 'Travel', 'Science', 'Comedy', 'Podcasts', 'Devotional'];
    show('Explore topics', topics.map(topic => row(topic, 'Discover ' + topic.toLowerCase() + ' videos',
      () => search(topic, topic + ' · Explore'))), '');
  }
  if (name === 'library') {
    const groups = [
      ['Saved', store.get('saved', []), 'Use Save on a video to keep it here.'],
      ['History', seen, 'Videos you watch appear here.'],
      ['Following', store.get('follows', []).map(c => ({ channel: c })), 'Follow a channel from its video.'],
      ['Queue', queue, 'Use + Queue on any video.']
    ];
    show('Your library · stored on this device', groups.map(([label, items, empty]) =>
      row(label, items.length + (label === 'Following' ? ' channels' : ' videos'), () => {
        if (label === 'Following') show('Following', items.map(x => row(x.channel, 'Show videos', () => search(x.channel))), empty);
        else if (label === 'Queue') go('queue');
        else show(label, cards(items), empty);
      })), '');
  }
  if (name === 'history') show('History', cards(seen), 'Videos you watch appear here.');
  if (name === 'saved') show('Saved', cards(store.get('saved', [])), 'Use Save on a video to keep it here.');
  if (name === 'follows') show('Following', store.get('follows', []).map(c => row(c, 'Show videos', () => search(c))),
                               'Follow a channel from its video.');
  if (name === 'queue') show('Up next', queue.map((v, i) => row(v.title, metaLine(v, true),
    () => { queue.splice(i, 1); open(v); }, v, { label: 'Remove', run: () => { queue.splice(i, 1); go('queue'); } })),
    'Use + Queue on any video.');
  if (name === 'settings') {
    $('tools').hidden = true;
    $('settings-autoplay').textContent = 'Autoplay ' + (store.get('autoplay', true) ? 'on' : 'off');
    $('settings-autoplay').setAttribute('aria-pressed', store.get('autoplay', true));
    $('settings-quality').value = String(store.get('height', 720));
    show('Settings', [], '');
  }
}

function unload() {
  for (const m of [video, audio]) { m.pause(); m.removeAttribute('src'); m.load(); }
}
function close() {
  closePlayerSettings(); remember(); ++playRequest; current = null; unload();
  player.hidden = true; player.classList.remove('mini'); $('meta').textContent = ''; $('meta').hidden = true;
}

function remember() {
  if (!current || !video.duration) return;
  const positions = store.get('positions', {});
  delete positions[current.id];
  const t = video.currentTime;
  if (t > 5 && t < video.duration - 10) positions[current.id] = Math.floor(t);
  store.set('positions', Object.fromEntries(Object.entries(positions).slice(-200)));
}

function labels() {
  const following = store.get('follows', []).includes(current.channel);
  const saved = store.get('saved', []).some(v => v.id === current.id);
  $('follow').textContent = following ? 'Following ✓' : 'Follow';
  $('follow').setAttribute('aria-pressed', following);
  $('save').textContent = saved ? 'Saved ✓' : 'Save';
  $('save').setAttribute('aria-pressed', saved);
}
function toggles() {
  const auto = store.get('autoplay', true);
  $('autoplay').textContent = 'Autoplay · ' + (auto ? 'On' : 'Off');
  $('autoplay').setAttribute('aria-pressed', auto);
  $('loop').textContent = 'Loop · ' + (video.loop ? 'On' : 'Off');
  $('loop').setAttribute('aria-pressed', video.loop);
}

async function open(item) {
  remember();
  const mine = ++playRequest, browsing = ++viewRequest;
  if (current) played.push(current.id);
  current = null; retried = false; unload();
  player.hidden = false; player.classList.remove('mini'); mark(''); $('tools').hidden = true;
  $('title').textContent = item.title; $('expand').textContent = item.title;
  $('meta').textContent = metaLine(item, false); $('meta').hidden = !$('meta').textContent;
  show('', [], 'Loading…'); scrollTo(0, 0);
  try {
    const data = await api('/api/watch?id=' + encodeURIComponent(item.id));
    if (mine !== playRequest) return;
    current = data; related = [];
    $('title').textContent = data.title; $('expand').textContent = data.title;
    $('channel').textContent = data.channel;
    // The service's answer wins; a figure it lacks falls back to the list entry, else stays blank.
    const info = { views: data.views ?? item.views, uploadDate: data.uploadDate ?? item.uploadDate,
      channelId: data.channelId ?? item.channelId };
    current.channelId = info.channelId;
    $('meta').textContent = metaLine(info, false); $('meta').hidden = !$('meta').textContent;
    $('about').textContent = data.description;
    const options = data.videos.map((v, i) => new Option(v.height + 'p', i));
    if (data.audio) options.push(new Option('Audio only', 'audio'));
    $('quality').replaceChildren(...options);
    if (!options.length) { $('status').textContent = 'No playable format for this video.'; return; }
    const wanted = store.get('height', 720), best = data.videos.findIndex(v => v.height <= wanted);
    $('quality').value = wanted === 0 && data.audio ? 'audio' : best >= 0 ? best
      : data.videos.length ? data.videos.length - 1 : 'audio';
    play(store.get('positions', {})[data.id] || 0);
    labels(); toggles();
    store.set('history', [entry(Object.assign({}, data, info)), ...store.get('history', []).filter(v => v.id !== data.id)].slice(0, 100));
    if ('mediaSession' in navigator) navigator.mediaSession.metadata = new MediaMetadata({ title: data.title, artist: data.channel,
      artwork: [{ src: 'https://i.ytimg.com/vi/' + data.id + '/hqdefault.jpg' }] });
    if (browsing === viewRequest) $('status').textContent = '';
    const more = await api('/api/search?limit=13&q=' + encodeURIComponent(data.channel || data.title));
    if (mine !== playRequest) return;
    related = more.filter(v => v.id !== data.id);
    if (browsing === viewRequest) show('More like this', cards(related), '');
  } catch (e) { if (mine === playRequest) $('status').textContent = e.message; }
}

function next() {
  const item = queue.shift() || related.find(v => !played.includes(v.id));
  if (item) open(item);
  if (view === 'queue' && player.classList.contains('mini')) go('queue');
}

// High resolutions arrive as separate picture and sound, so a second element follows the video.
function play(at) {
  const v = current.videos[$('quality').value];
  audio.pause(); audio.removeAttribute('src');
  video.poster = v ? '' : 'https://i.ytimg.com/vi/' + current.id + '/hqdefault.jpg';
  resumeAt = at;
  video.src = v ? v.url : current.audio;
  if (v && !v.hasAudio) { audio.src = current.audio; audio.volume = video.volume; audio.muted = video.muted; }
  video.playbackRate = Number($('speed').value);
  video.play().catch(() => { /* the browser wants a tap first */ });
}
const split = () => audio.hasAttribute('src');
function align() { if (split() && Math.abs(audio.currentTime - video.currentTime) > 0.25) audio.currentTime = video.currentTime; }
const toggle = () => { if (video.paused) video.play().catch(() => {}); else video.pause(); };
const skip = seconds => { video.currentTime = Math.max(0, Math.min(video.duration || 0, video.currentTime + seconds)); };

function wake() {
  stage.classList.remove('idle'); clearTimeout(idleTimer);
  if (!video.paused) idleTimer = setTimeout(() => stage.classList.add('idle'), 2800);
}
function icons() { $('toggle').textContent = $('miniToggle').textContent = video.paused ? '▶' : '❚❚'; wake(); }
function progress() {
  const d = video.duration || 0;
  $('seek').value = d ? Math.round(video.currentTime / d * 1000) : 0;
  $('time').textContent = clock(video.currentTime) + ' / ' + clock(d);
}

video.addEventListener('loadedmetadata', () => {
  if (resumeAt && resumeAt < video.duration) video.currentTime = resumeAt;
  resumeAt = 0; progress();
});
video.addEventListener('playing', () => { if (split()) { align(); audio.play().catch(() => video.pause()); } });
for (const name of ['pause', 'waiting', 'ended']) video.addEventListener(name, () => audio.pause());
video.addEventListener('play', icons);
video.addEventListener('pause', () => { icons(); remember(); });
video.addEventListener('seeking', () => { if (split()) audio.currentTime = video.currentTime; });
video.addEventListener('timeupdate', () => {
  align(); progress();
  if (Date.now() - savedAt > 5000) { savedAt = Date.now(); remember(); }
});
video.addEventListener('ratechange', () => { audio.playbackRate = video.playbackRate; });
video.addEventListener('volumechange', () => { audio.volume = video.volume; audio.muted = video.muted; });
video.addEventListener('ended', () => { remember(); if (store.get('autoplay', true)) next(); });

// Online links expire; fetch fresh ones once and carry on from the same moment.
video.addEventListener('error', async () => {
  if (!current || !video.hasAttribute('src')) return;
  if (retried) { $('status').textContent = 'Playback failed. Try another quality.'; return; }
  retried = true;
  const mine = playRequest, at = video.currentTime || resumeAt, choice = $('quality').value;
  try {
    const fresh = await api('/api/watch?fresh=1&id=' + current.id);
    if (mine !== playRequest) return;
    current = fresh; $('quality').value = choice; play(at);
  } catch (e) { if (mine === playRequest) $('status').textContent = e.message; }
});

// One tap shows controls; double-tap on either side skips 10 seconds.
let lastTap = 0;
video.addEventListener('click', e => {
  if (player.classList.contains('mini')) { expand(); return; }
  const now = Date.now(), box = video.getBoundingClientRect();
  if (now - lastTap < 300) skip(e.clientX - box.left < box.width / 2 ? -10 : 10);
  lastTap = now; wake();
});
stage.addEventListener('pointermove', wake);
stage.addEventListener('focusin', wake);
function expand() { ++viewRequest; mark(''); $('tools').hidden = true; player.classList.remove('mini'); scrollTo(0, 0);
  show(related.length ? 'More like this' : '', cards(related), ''); }

const playerSettings = $('player-settings');
const settingsToggle = $('player-settings-toggle');
function closePlayerSettings() {
  playerSettings.hidden = true;
  settingsToggle.setAttribute('aria-expanded', 'false');
}
settingsToggle.onclick = () => {
  playerSettings.hidden = !playerSettings.hidden;
  settingsToggle.setAttribute('aria-expanded', String(!playerSettings.hidden));
  wake();
};
$('player-settings-close').onclick = closePlayerSettings;
document.addEventListener('pointerdown', e => {
  if (!playerSettings.hidden && !playerSettings.contains(e.target) && e.target !== settingsToggle)
    closePlayerSettings();
});
document.addEventListener('keydown', e => {
  if (e.key === 'Escape') closePlayerSettings();
});
$('toggle').onclick = $('miniToggle').onclick = toggle;
$('back').onclick = () => skip(-10);
$('forward').onclick = () => skip(10);
$('seek').oninput = () => { if (video.duration) video.currentTime = $('seek').value / 1000 * video.duration; wake(); };
$('next').onclick = next;
$('expand').onclick = expand;
$('close').onclick = close;
$('full').onclick = () => {
  if (document.fullscreenElement) document.exitFullscreen();
  else stage.requestFullscreen?.().then(() => screen.orientation?.lock?.('landscape').catch(() => {})).catch(() => {});
};
$('pip').hidden = !document.pictureInPictureEnabled;
$('pip').onclick = () => video.requestPictureInPicture().catch(() => { $('status').textContent = 'Pop out is not available now.'; });
$('speed').replaceChildren(...[0.5, 0.75, 1, 1.25, 1.5, 1.75, 2].map(r => new Option(r + '×', r)));
$('speed').value = store.get('speed', 1);
$('speed').onchange = () => {
  video.playbackRate = video.defaultPlaybackRate = Number($('speed').value);
  store.set('speed', Number($('speed').value)); closePlayerSettings();
};
$('sleep').onchange = () => {
  clearTimeout(sleepTimer);
  const minutes = Number($('sleep').value);
  if (minutes) sleepTimer = setTimeout(() => { video.pause(); $('sleep').value = '0'; }, minutes * 60000);
};
$('autoplay').onclick = () => { store.set('autoplay', !store.get('autoplay', true)); toggles(); };
$('loop').onclick = () => { video.loop = !video.loop; toggles(); };
$('quality').onchange = () => {
  const v = current.videos[$('quality').value];
  store.set('height', v ? v.height : 0);
  retried = false; $('status').textContent = ''; play(video.currentTime); closePlayerSettings();
};
$('follow').onclick = () => {
  if (!current) return;
  const f = store.get('follows', []), c = current.channel;
  store.set('follows', f.includes(c) ? f.filter(x => x !== c) : [c, ...f]); labels();
};
$('save').onclick = () => {
  if (!current) return;
  const s = store.get('saved', []), rest = s.filter(v => v.id !== current.id);
  store.set('saved', rest.length < s.length ? rest : [entry(current), ...s]); labels();
};
$('channel').onclick = () => {
  if (!current) return;
  if (current.channelId) openChannel(current.channelId, current.channel); else search(current.channel);
};

// Backups are plain JSON. Restoring accepts only well-formed entries.
$('export').onclick = () => {
  const data = Object.fromEntries(['saved', 'follows', 'history'].map(k => [k, store.get(k, [])]));
  const a = el('a');
  a.href = URL.createObjectURL(new Blob([JSON.stringify(data)], { type: 'application/json' }));
  a.download = 'ay-srot-backup.json'; a.click();
  setTimeout(() => URL.revokeObjectURL(a.href), 1000);
};
$('import').onclick = () => $('file').click();
$('file').onchange = async () => {
  try {
    const file = $('file').files[0];
    if (!file || file.size > 1e6) throw new Error();
    const data = JSON.parse(await file.text());
    const videos = list => (Array.isArray(list) ? list : []).filter(v => v && /^[\w-]{11}$/.test(v.id)
      && typeof v.title === 'string' && typeof v.channel === 'string').map(entry);
    const merge = (key, items, id) => store.set(key, [...new Map([...store.get(key, []), ...items].map(i => [id(i), i])).values()].slice(0, 500));
    merge('saved', videos(data.saved), v => v.id);
    merge('history', videos(data.history), v => v.id);
    merge('follows', (Array.isArray(data.follows) ? data.follows : []).filter(c => typeof c === 'string'), c => c);
    go('history'); $('status').textContent = 'Backup restored.';
  } catch { $('status').textContent = 'That file is not a valid backup.'; }
  $('file').value = '';
};

$('settings-autoplay').onclick = () => {
  store.set('autoplay', !store.get('autoplay', true));
  $('settings-autoplay').textContent = 'Autoplay ' + (store.get('autoplay', true) ? 'on' : 'off');
  $('settings-autoplay').setAttribute('aria-pressed', store.get('autoplay', true));
  toggles();
};
$('settings-quality').onchange = () => {
  store.set('height', Number($('settings-quality').value));
  if (current) {
    const wanted = store.get('height', 720);
    const index = current.videos.findIndex(v => v.height <= wanted);
    $('quality').value = wanted === 0 && current.audio ? 'audio' : index >= 0 ? String(index) : String(Math.max(0, current.videos.length - 1));
    play(video.currentTime);
  }
};
$('settings-export').onclick = () => $('export').click();
$('settings-import').onclick = () => $('import').click();
$('settings-wipe').onclick = () => $('wipe').click();

$('wipe').onclick = () => {
  if (!confirm('Clear watch history, resume points and recent searches?')) return;
  for (const key of ['history', 'searches']) store.set(key, []);
  store.set('positions', {}); suggestions(); go('history');
};

$('search').onsubmit = e => { e.preventDefault(); const text = $('q').value.trim(); if (text) { $('q').blur(); search(text); } };
document.querySelectorAll('nav button').forEach(b => { b.onclick = () => go(b.dataset.view); });
document.addEventListener('keydown', e => {
  if (!current || /INPUT|SELECT|BUTTON|SUMMARY/.test(e.target.tagName) || e.ctrlKey || e.metaKey || e.altKey) return;
  const keys = { ' ': toggle, k: toggle, j: () => skip(-10), l: () => skip(10), f: () => $('full').click(), m: () => { video.muted = !video.muted; } };
  if (keys[e.key]) { e.preventDefault(); keys[e.key](); }
});
if ('mediaSession' in navigator) {
  const actions = { play: toggle, pause: toggle, nexttrack: next, seekbackward: () => skip(-10), seekforward: () => skip(10),
                    seekto: d => { video.currentTime = d.seekTime; } };
  for (const [name, handler] of Object.entries(actions)) { try { navigator.mediaSession.setActionHandler(name, handler); } catch { /* unsupported */ } }
}
addEventListener('pagehide', remember);
if ('serviceWorker' in navigator) navigator.serviceWorker.register('/sw.js').catch(() => {});
suggestions(); go('home');
