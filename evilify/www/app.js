"use strict";
const $ = (s) => document.querySelector(s);
const audio = $("#audio");
const byId = Object.fromEntries(SONGS.map((s) => [s.id, s]));
const OMG = "oh_my_god";

const state = {
  queue: SONGS.map((s) => s.id), idx: 0, current: null,
  shuffle: false, repeat: false, inAd: false, songsSinceAd: 0, adIdx: 0,
  liked: new Set(JSON.parse(localStorage.getItem("evilify.liked") || '["oh_my_god"]')),
  recent: JSON.parse(localStorage.getItem("evilify.recent") || "[]"),
  omgCount: Number(localStorage.getItem("evilify.omg") || 0),
};

const chance = (p) => Math.random() < p;
const pick = (a) => a[Math.floor(Math.random() * a.length)];
const fmt = (s) => (isFinite(s) ? `${Math.floor(s / 60)}:${String(Math.floor(s % 60)).padStart(2, "0")}` : "0:00");
const save = () => {
  localStorage.setItem("evilify.liked", JSON.stringify([...state.liked]));
  localStorage.setItem("evilify.recent", JSON.stringify(state.recent));
  localStorage.setItem("evilify.omg", String(state.omgCount));
};

let toastTimer;
function toast(msg, ms = 2600) {
  const t = $("#toast"); t.textContent = msg; t.classList.add("show");
  clearTimeout(toastTimer); toastTimer = setTimeout(() => t.classList.remove("show"), ms);
}

function modal(build, cls = "") {
  const card = $("#modalCard"); card.className = "modal-card " + cls; card.replaceChildren();
  build(card); $("#modal").classList.remove("hidden");
}
const closeModal = () => $("#modal").classList.add("hidden");
$("#modal").addEventListener("click", (e) => { if (e.target.id === "modal") closeModal(); });

function el(tag, props = {}, ...kids) {
  const n = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === "on") n.addEventListener("click", v); else if (k === "cls") n.className = v; else n[k] = v;
  }
  n.append(...kids); return n;
}

// ------------------------------------------------------------ rendering
function row(song, from) {
  return el("button", { cls: "row" + (state.current === song.id && !state.inAd ? " playing" : ""), on: () => playFrom(song.id, from) },
    el("img", { src: `art/${song.id}.png`, alt: "" }),
    el("div", { cls: "meta" }, el("b", { textContent: song.title }), el("small", { textContent: `${song.artist} · ${song.plays} plays` })));
}

function renderHome() {
  const h = new Date().getHours();
  $("#greeting").textContent = h < 12 ? "Good morning. Unfortunately." : h < 18 ? "Good afternoon. Regrettably." : "Good evening. Unfortunately.";
  $("#quickGrid").replaceChildren(...SONGS.slice(0, 6).map((s) =>
    el("button", { on: () => playFrom(s.id, "Home") }, el("img", { src: `art/${s.id}.png`, alt: "" }), el("span", { textContent: s.title }))));
  const card = (s) => el("button", { on: () => playFrom(s.id, "Made For You (Against Your Will)") },
    el("img", { src: `art/${s.id}.png`, alt: "" }), el("b", { textContent: s.title }), el("small", { textContent: s.note }));
  $("#shelfMade").replaceChildren(...[...SONGS].reverse().map(card));
  const recent = state.recent.map((id) => byId[id]).filter(Boolean);
  $("#shelfRecent").replaceChildren(...(recent.length ? recent : [byId[OMG]]).map(card));
}

function renderLibrary() {
  const liked = SONGS.filter((s) => state.liked.has(s.id));
  $("#likedCount").textContent = `${liked.length} song${liked.length === 1 ? "" : "s"} · all of them mistakes`;
  $("#likedList").replaceChildren(...(liked.length ? liked.map((s) => row(s, "Liked Songs"))
    : [el("p", { cls: "empty", textContent: "You haven't liked anything. Correct." })]));
  $("#allList").replaceChildren(...SONGS.map((s) => row(s, "Songs That Should Not Exist")));
}

function renderSearch() {
  const q = $("#searchInput").value.trim();
  const out = $("#searchResults");
  if (!q) {
    out.replaceChildren(el("p", { cls: "search-msg", textContent: "Browse all: there is only one genre here and it's \"why\"." }),
      ...SONGS.map((s) => row(s, "Search")));
    return;
  }
  const hits = SONGS.filter((s) => (s.title + " " + s.artist).toLowerCase().includes(q.toLowerCase()));
  const msg = el("p", { cls: "search-msg" });
  if (hits.length && !chance(0.3)) {
    msg.textContent = "We found it. We're as surprised as you.";
    out.replaceChildren(msg, ...hits.map((s) => row(s, "Search")));
  } else {
    msg.append("No results for ", el("q", { textContent: q }), ". Did you mean:");
    out.replaceChildren(msg, row(byId[OMG], "Search"));
  }
}

function renderAll() { renderHome(); renderLibrary(); renderSearch(); syncHearts(); }

// ------------------------------------------------------------ navigation
document.querySelectorAll("#tabs button").forEach((b) => b.addEventListener("click", () => {
  document.querySelectorAll("#tabs button").forEach((x) => x.classList.toggle("on", x === b));
  document.querySelectorAll(".view").forEach((v) => v.classList.toggle("active", v.id === "view-" + b.dataset.view));
  $("#views").scrollTop = 0;
  if (b.dataset.view === "search" && chance(0.25)) toast("Searching for happiness? Wrong app.");
}));
document.querySelectorAll(".chip[data-evil]").forEach((c) => c.addEventListener("click", () => toast(c.dataset.evil, 3200)));
$("#searchInput").addEventListener("input", renderSearch);

// ------------------------------------------------------------ playback
function loadTrack(id, isAd = false) {
  state.inAd = isAd;
  state.current = id;
  audio.src = `audio/${id}.mp3`;
  audio.play().catch(() => {});
  const s = isAd ? { title: "Evilify Premium", artist: "Advertisement", id: "jingle" } : byId[id];
  const art = `art/${isAd ? "jingle" : id}.png`;
  $("#miniArt").src = art; $("#bigArt").src = art;
  $("#miniTitle").textContent = s.title; $("#bigTitle").textContent = s.title;
  $("#miniArtist").textContent = s.artist; $("#bigArtist").textContent = s.artist;
  $("#adBadge").classList.toggle("hidden", !isAd);
  $("#mini").classList.remove("hidden");
  $("#player").style.setProperty("--tint", isAd ? "#333" : tintFor(id));
  if (!isAd) {
    state.recent = [id, ...state.recent.filter((x) => x !== id)].slice(0, 8);
    if (id === OMG) state.omgCount++;
    save();
  }
  renderLyrics(); syncHearts(); renderLibrary(); renderSearch(); renderHome();
}

const TINTS = { oh_my_god: "#8a7400", toaster: "#8a4a10", recorder: "#1e6a8a", microwave: "#0e6a3a",
  lego: "#3a1060", aux: "#8a2a64", wifi: "#4a3a8a", jingle: "#7a1020" };
const tintFor = (id) => TINTS[id] || "#7a1020";

function playFrom(id, from) {
  $("#playingFrom").textContent = from;
  state.queue = SONGS.map((s) => s.id);
  state.idx = state.queue.indexOf(id);
  loadTrack(id);
}

function maybeAd() {
  if (state.songsSinceAd >= 2) {
    state.songsSinceAd = 0;
    loadTrack(ADS[state.adIdx++ % ADS.length], true);
    return true;
  }
  return false;
}

function advance(userSkipped) {
  if (state.inAd) {
    if (userSkipped) { toast("You can't skip ads. That's a Premium feature. Premium costs 1 soul."); return; }
  } else {
    state.songsSinceAd++;
    if (maybeAd()) return;
  }
  if (state.shuffle) {
    // "random"
    state.idx = chance(0.6) ? state.queue.indexOf(OMG) : Math.floor(Math.random() * state.queue.length);
    if (state.queue[state.idx] === state.current && !state.inAd) toast("Shuffle picked the same song. Shuffle has spoken.");
  } else if (userSkipped && chance(0.12)) {
    toast("Skip denied. You will finish this song.");
    state.songsSinceAd--;
    return;
  } else {
    state.idx = (state.idx + 1) % state.queue.length;
  }
  loadTrack(state.queue[state.idx]);
}

audio.addEventListener("ended", () => {
  if (state.repeat && !state.inAd) { audio.currentTime = 0; audio.play(); return; }
  advance(false);
});

function back() {
  if (state.inAd) return toast("Going back won't save you from the ad.");
  if (audio.currentTime > 3) { audio.currentTime = 0; return; }
  state.idx = (state.idx - 1 + state.queue.length) % state.queue.length;
  loadTrack(state.queue[state.idx]);
}

let refusing = false;
function togglePlay() {
  if (!state.current) return playFrom(OMG, "Evilify's insistence");
  if (audio.paused) { audio.play(); return; }
  if (refusing) return;
  if (state.inAd) return toast("Pausing ads is a Premium feature.");
  if (chance(0.14)) {
    refusing = true; toast("No.");
    setTimeout(() => { audio.pause(); refusing = false; toast("...fine."); }, 1800);
    return;
  }
  audio.pause();
}

function syncPlayIcons() {
  const icon = audio.paused ? "▶" : "❚❚";
  $("#miniPlay").textContent = icon; $("#playBtn").textContent = icon;
  $("#player").classList.toggle("playing", !audio.paused);
}
audio.addEventListener("play", syncPlayIcons);
audio.addEventListener("pause", syncPlayIcons);

audio.addEventListener("timeupdate", () => {
  const p = audio.duration ? audio.currentTime / audio.duration : 0;
  $("#miniProgress").style.width = p * 100 + "%";
  if (!seeking) { $("#seek").value = Math.round(p * 1000); $("#seek").style.setProperty("--p", p * 100 + "%"); }
  $("#tCur").textContent = fmt(audio.currentTime); $("#tDur").textContent = fmt(audio.duration);
});

let seeking = false;
$("#seek").addEventListener("input", (e) => { seeking = true; e.target.style.setProperty("--p", e.target.value / 10 + "%"); });
$("#seek").addEventListener("change", (e) => {
  seeking = false;
  if (state.inAd) { toast("Nice try."); return; }
  if (audio.duration) audio.currentTime = (e.target.value / 1000) * audio.duration;
});

// ------------------------------------------------------------ hearts, the evil way
function syncHearts() {
  const on = state.current && !state.inAd && state.liked.has(state.current);
  for (const h of [$("#miniHeart"), $("#bigHeart")]) { h.textContent = on ? "♥" : "♡"; h.classList.toggle("on", !!on); }
}
function toggleLike() {
  const id = state.current; if (!id) return;
  if (state.inAd) return toast("You cannot like an ad. You can only endure it.");
  if (state.liked.has(id)) {
    if (id === OMG && chance(0.5)) { toast("You can't unlike this one. It's part of you now."); return; }
    state.liked.delete(id); toast("Removed from Liked Songs. Coward.");
  } else {
    state.liked.add(id);
    const others = [...state.liked].filter((x) => x !== id && x !== OMG);
    if (others.length && chance(0.5)) {
      const gone = pick(others); state.liked.delete(gone);
      toast(`Liked! To make room, we unliked "${byId[gone].title}".`, 3200);
    } else toast("Added to Liked Songs. We'll remember this.");
  }
  save(); syncHearts(); renderLibrary();
}

// ------------------------------------------------------------ lyrics
function renderLyrics() {
  const box = $("#lyrics"); box.replaceChildren();
  const s = state.inAd ? byId.jingle : byId[state.current];
  if (!s) return;
  box.append(el("span", { cls: "note", textContent: s.note }), s.lyrics);
}

// ------------------------------------------------------------ premium + wrapped
function premium() {
  modal((c) => {
    c.append(el("img", { src: "art/logo.png", alt: "" }), el("h3", { textContent: "Evilify Premium" }),
      el("p", { textContent: "Unlimited skips*. No ads**. High quality audio***.\nOnly 1 soul per month. Cancel anytime****." }),
      el("div", { cls: "actions" },
        el("button", { cls: "pill red", textContent: "Pay with soul", on: () => {
          closeModal(); toast("Payment declined: your soul is already on file from a previous subscription.", 4000);
        } }),
        el("button", { cls: "pill ghost", textContent: "No thanks", on: () => { closeModal(); toast("We'll ask again in 4 minutes."); } })),
      el("p", { textContent: "* not unlimited  ** ads  *** it's 64kbps  **** you can't", style: "font-size:11px;margin:14px 0 0" }));
  });
}
$("#premiumBtn").addEventListener("click", premium);

function wrapped() {
  const n = Math.max(state.omgCount, 1) * 4812;
  modal((c) => {
    c.append(el("img", { src: "art/logo.png", alt: "" }), el("h3", { textContent: "Your Evilify Wrapped" }),
      el("p", { textContent: "You listened to" }), el("div", { cls: "big", textContent: n.toLocaleString() + "×" }),
      el("p", { textContent: "\"Oh My God I Can't Believe This\". You are in the top 0.0001% of listeners who should be stopped." }),
      el("p", { textContent: "Your listening personality: The Disbeliever. Your aura is a microwave beep." }),
      el("div", { cls: "actions" }, el("button", { cls: "pill", textContent: "Share (please don't)", on: () => {
        closeModal(); toast("Sharing disabled to protect your friends.");
      } })));
  }, "wrapped");
}
$("#wrappedBtn").addEventListener("click", wrapped);

// ------------------------------------------------------------ wiring
$("#miniPlay").addEventListener("click", (e) => { e.stopPropagation(); togglePlay(); });
$("#miniHeart").addEventListener("click", (e) => { e.stopPropagation(); toggleLike(); });
$("#mini").addEventListener("click", () => $("#player").classList.add("open"));
$("#closePlayer").addEventListener("click", () => $("#player").classList.remove("open"));
$("#playBtn").addEventListener("click", togglePlay);
$("#nextBtn").addEventListener("click", () => advance(true));
$("#prevBtn").addEventListener("click", back);
$("#bigHeart").addEventListener("click", toggleLike);
$("#lyricsBtn").addEventListener("click", () => $("#lyrics").classList.toggle("hidden"));
$("#playAllBtn").addEventListener("click", () => playFrom(SONGS[0].id, "Songs That Should Not Exist"));
$("#shuffleBtn").addEventListener("click", (e) => {
  state.shuffle = !state.shuffle; e.currentTarget.classList.toggle("on", state.shuffle);
  toast(state.shuffle ? "Shuffle on. (It'll mostly be \"Oh My God I Can't Believe This\".)" : "Shuffle off. Shuffle is hurt.");
});
$("#repeatBtn").addEventListener("click", (e) => {
  state.repeat = !state.repeat; e.currentTarget.classList.toggle("on", state.repeat);
  toast(state.repeat ? "Repeat on. You asked for this." : "Repeat off.");
});

// Android back button: close whatever is on top; false means "leave the app".
window.evilBack = () => {
  if (!$("#modal").classList.contains("hidden")) { closeModal(); return true; }
  if ($("#player").classList.contains("open")) { $("#player").classList.remove("open"); return true; }
  return false;
};

renderAll();
setTimeout(() => toast("Welcome to Evilify. There is no escape. Tap a song."), 600);
