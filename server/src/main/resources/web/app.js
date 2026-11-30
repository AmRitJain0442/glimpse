// Glimpse in the browser: sends each request to the server's assistant engine and shows
// (and speaks) what Glimpse says. No frameworks, no trackers.
(function () {
  'use strict';

  var log = document.getElementById('log');
  var form = document.getElementById('form');
  var input = document.getElementById('request');
  var working = document.getElementById('working');
  var speakToggle = document.getElementById('speak');
  var mic = document.getElementById('mic');
  var gemini = document.getElementById('gemini');
  var about = document.getElementById('about');
  var lastWasQuestion = false;

  var session = (function () {
    try {
      var id = localStorage.getItem('glimpse-session');
      if (!id) {
        id = (window.crypto && crypto.randomUUID) ? crypto.randomUUID() : String(Date.now()) + '-' + Math.random().toString(36).slice(2, 10);
        localStorage.setItem('glimpse-session', id);
      }
      return id;
    } catch (e) {
      return String(Date.now()) + '-' + Math.random().toString(36).slice(2, 10);
    }
  })();

  try { speakToggle.checked = localStorage.getItem('glimpse-speak') !== 'off'; } catch (e) {}
  speakToggle.addEventListener('change', function () {
    try { localStorage.setItem('glimpse-speak', speakToggle.checked ? 'on' : 'off'); } catch (e) {}
    if (!speakToggle.checked && window.speechSynthesis) speechSynthesis.cancel();
  });

  fetch('/api/status').then(function (r) { return r.json(); }).then(function (s) {
    gemini.textContent = s.gemini ? 'Gemini on' : 'Gemini key not set';
    gemini.classList.add(s.gemini ? 'chip--on' : 'chip--off');
    gemini.title = s.gemini
      ? 'Open questions and errands are understood by ' + s.model + '.'
      : 'Built-in commands work. Add GEMINI_API_KEY to .env for open questions.';
    if (s.site) about.hidden = false;
  }).catch(function () { gemini.textContent = 'Offline'; });

  function add(from, text, question) {
    var li = document.createElement('li');
    li.className = 'msg msg--' + (from === 'you' ? 'you' : 'glimpse') + (question ? ' msg--question' : '');
    var who = document.createElement('span');
    who.className = 'msg__who';
    who.textContent = from === 'you' ? 'You' : 'Glimpse';
    var p = document.createElement('p');
    p.textContent = text;
    li.appendChild(who);
    li.appendChild(p);
    log.appendChild(li);
    log.scrollTop = log.scrollHeight;
  }

  function speak(text) {
    if (!speakToggle.checked || !window.speechSynthesis) return;
    var u = new SpeechSynthesisUtterance(text);
    u.lang = 'en-IN';
    u.rate = 1.15;
    speechSynthesis.speak(u);
  }

  function show(reply) {
    (reply.messages || []).forEach(function (m) {
      if (m.from === 'you') return; // already shown when sent
      add('glimpse', m.text, m.question);
      speak(m.text);
    });
    lastWasQuestion = !!reply.awaitingAnswer;
    input.placeholder = lastWasQuestion ? 'Your answer…' : 'Ask Glimpse…  e.g. sugar 142 fasting';
    working.hidden = !reply.working;
    if (reply.working) setTimeout(poll, 1000);
  }

  function post(path, body) {
    return fetch(path, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(body)
    }).then(function (r) {
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    });
  }

  function poll() {
    post('/api/poll', { session: session }).then(show).catch(function () { working.hidden = true; });
  }

  function send(text) {
    text = (text || '').trim();
    if (!text) return;
    if (window.speechSynthesis) speechSynthesis.cancel();
    add('you', text);
    input.value = '';
    working.hidden = false;
    post('/api/ask', { session: session, text: text }).then(show).catch(function () {
      working.hidden = true;
      add('glimpse', "I couldn't reach the Glimpse server. Check that it's running and try again.");
    });
  }

  form.addEventListener('submit', function (e) {
    e.preventDefault();
    send(input.value);
    input.focus();
  });

  document.getElementById('examples').addEventListener('click', function (e) {
    var b = e.target.closest('button');
    if (b) send(b.textContent);
  });

  // Speech to text where the browser has it (Chrome, Edge, Safari). Click to start, click to stop.
  var Recognition = window.SpeechRecognition || window.webkitSpeechRecognition;
  if (!Recognition) {
    mic.hidden = true;
  } else {
    var rec = null;
    mic.addEventListener('click', function () {
      if (rec) { rec.stop(); return; }
      if (window.speechSynthesis) speechSynthesis.cancel();
      rec = new Recognition();
      rec.lang = 'en-IN';
      rec.interimResults = true;
      rec.maxAlternatives = 1;
      var finalText = '';
      rec.onresult = function (ev) {
        var interim = '';
        for (var i = ev.resultIndex; i < ev.results.length; i++) {
          if (ev.results[i].isFinal) finalText += ev.results[i][0].transcript;
          else interim += ev.results[i][0].transcript;
        }
        input.value = (finalText + interim).trim();
      };
      rec.onend = function () {
        mic.setAttribute('aria-pressed', 'false');
        rec = null;
        if (finalText.trim()) send(finalText);
      };
      rec.onerror = function () { mic.setAttribute('aria-pressed', 'false'); };
      mic.setAttribute('aria-pressed', 'true');
      rec.start();
    });
  }
})();
