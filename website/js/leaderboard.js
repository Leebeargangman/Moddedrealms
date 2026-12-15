/* Box leaderboard page: loads /api/leaderboard and refreshes it every minute. */
(function () {
  "use strict";

  var REFRESH_MS = 60 * 1000;
  var grid = document.querySelector("[data-lb-grid]");
  var podium = document.querySelector("[data-lb-podium]");
  var statusEl = document.querySelector("[data-lb-status]");
  var statusText = document.querySelector("[data-lb-status-text]");
  var errorEl = document.querySelector("[data-lb-error]");
  if (!grid) return;

  var data = null;
  var timer = null;

  var UNITS = ["K", "M", "B", "T", "Qa", "Qi", "Sx", "Sp", "Oc", "No", "Dc", "UDc", "DDc", "TDc", "QaDc", "QiDc", "SxDc", "SpDc", "OcDc", "NoDc", "Vg"];

  /** Same short numbers as in-game: 1.2K, 34.5M, 183T... */
  function short(v) {
    v = Number(v) || 0;
    if (v < 1000) return v < 10 && v !== Math.floor(v) ? v.toFixed(1) : String(Math.floor(v));
    var u = -1;
    while (v >= 1000 && u < UNITS.length - 1) {
      v /= 1000;
      u++;
    }
    var s = v >= 100 ? v.toFixed(0) : v >= 10 ? v.toFixed(1) : v.toFixed(2);
    if (s.indexOf(".") >= 0) s = s.replace(/0+$/, "").replace(/\.$/, "");
    return s + UNITS[u];
  }

  function duration(minutes) {
    minutes = Math.floor(minutes);
    if (minutes < 60) return minutes + "m";
    var h = Math.floor(minutes / 60);
    if (h < 24) return h + "h " + (minutes % 60) + "m";
    return Math.floor(h / 24) + "d " + (h % 24) + "h";
  }

  function valueText(board, row) {
    switch (board.unit) {
      case "money":
        return "$" + short(row.value);
      case "rank":
        return (row.rebirths > 0 ? "✪" + row.rebirths + " • " : "") + "Rank " + row.rank;
      case "minutes":
        return duration(row.value);
      default:
        return short(row.value) + (board.label ? " " + board.label : "");
    }
  }

  function exact(board, row) {
    if (board.unit === "money") return "$" + Math.floor(row.value).toLocaleString("en-US");
    if (board.unit === "rank") return row.rebirths + " rebirths, rank " + row.rank;
    if (board.unit === "minutes") return Math.floor(row.value).toLocaleString("en-US") + " minutes";
    return Math.floor(row.value).toLocaleString("en-US") + (board.label ? " " + board.label : "");
  }

  function el(tag, className, text) {
    var n = document.createElement(tag);
    if (className) n.className = className;
    if (text !== undefined && text !== null) n.textContent = text;
    return n;
  }

  function head(row, size) {
    var img = el("img", "lb-head");
    img.width = size;
    img.height = size;
    img.alt = "";
    img.loading = "lazy";
    img.decoding = "async";
    img.src = "https://mc-heads.net/avatar/" + (row.head || "MHF_Steve") + "/" + size * 2;
    img.addEventListener("error", function () {
      if (img.dataset.fallback) return;
      img.dataset.fallback = "1";
      img.src = "https://mc-heads.net/avatar/MHF_Steve/" + size * 2;
    });
    return img;
  }

  function nameEl(row) {
    var n = el("span", "lb-name", row.name);
    if (row.online) {
      var dot = el("span", "lb-online");
      dot.title = "Playing Box now";
      dot.setAttribute("aria-label", "online now");
      n.appendChild(dot);
    }
    return n;
  }

  function renderPodium(board) {
    podium.textContent = "";
    var top = board && board.rows.slice(0, 3);
    if (!top || !top.length) {
      podium.hidden = true;
      return;
    }
    // 2nd, 1st, 3rd from left to right, like a real podium.
    var order = top.length === 3 ? [1, 0, 2] : top.length === 2 ? [1, 0] : [0];
    order.forEach(function (i) {
      var row = top[i];
      var card = el("div", "lb-step lb-step--" + (i + 1));
      card.appendChild(el("span", "lb-step-place", String(i + 1)));
      card.appendChild(head(row, i === 0 ? 72 : 56));
      card.appendChild(nameEl(row));
      var v = el("span", "lb-step-value", valueText(board, row));
      v.title = exact(board, row);
      card.appendChild(v);
      podium.appendChild(card);
    });
    var caption = el("p", "lb-podium-title");
    caption.appendChild(el("span", "", "Richest on Box"));
    podium.insertBefore(caption, podium.firstChild);
    podium.hidden = false;
  }

  function renderBoard(board) {
    var card = el("article", "card hud lb-card");
    card.id = "board-" + board.id;
    var top = el("header", "lb-card-head");
    top.appendChild(el("h2", "", board.title));
    top.appendChild(el("p", "", board.note));
    card.appendChild(top);

    if (!board.rows.length) {
      card.appendChild(el("p", "lb-empty", "Nobody yet. Be the first!"));
      return card;
    }
    var list = el("ol", "lb-list");
    board.rows.forEach(function (row, i) {
      var li = el("li", "lb-row" + (i < 3 ? " lb-row--" + (i + 1) : ""));
      li.appendChild(el("span", "lb-pos", String(i + 1)));
      li.appendChild(head(row, 28));
      li.appendChild(nameEl(row));
      var v = el("span", "lb-value", valueText(board, row));
      v.title = exact(board, row);
      li.appendChild(v);
      list.appendChild(li);
    });
    card.appendChild(list);
    return card;
  }

  function ago(iso) {
    var s = Math.max(0, Math.round((Date.now() - Date.parse(iso)) / 1000));
    if (s < 10) return "just now";
    if (s < 60) return s + " seconds ago";
    var m = Math.round(s / 60);
    if (m < 60) return m === 1 ? "1 minute ago" : m + " minutes ago";
    var h = Math.round(m / 60);
    if (h < 48) return h === 1 ? "1 hour ago" : h + " hours ago";
    return Math.round(h / 24) + " days ago";
  }

  function renderStatus() {
    if (!data) return;
    if (!data.updatedAt) {
      statusEl.dataset.state = "offline";
      statusText.textContent = "Waiting for the first stats from the Box server.";
      return;
    }
    statusEl.dataset.state = data.live ? "online" : "offline";
    var parts = [];
    if (data.live) parts.push(data.online === 1 ? "1 player on Box now" : data.online + " players on Box now");
    else parts.push("Box server is offline");
    parts.push(data.players + " players ranked");
    parts.push("updated " + ago(data.updatedAt));
    statusText.textContent = parts.join(" • ");
  }

  function render() {
    grid.textContent = "";
    var boards = data.boards || [];
    renderPodium(boards[0]);
    boards.forEach(function (b) {
      grid.appendChild(renderBoard(b));
    });
    renderStatus();
  }

  function load() {
    return fetch("/api/leaderboard", { headers: { Accept: "application/json" }, cache: "no-cache" })
      .then(function (res) {
        if (!res.ok) throw new Error("HTTP " + res.status);
        return res.json();
      })
      .then(function (json) {
        data = json;
        errorEl.hidden = true;
        render();
      })
      .catch(function () {
        if (!data) {
          statusEl.dataset.state = "offline";
          statusText.textContent = "Couldn't load the leaderboard.";
        }
        errorEl.textContent = "Couldn't reach the website to refresh the leaderboard. Trying again in a minute.";
        errorEl.hidden = false;
      });
  }

  function schedule() {
    clearInterval(timer);
    timer = setInterval(function () {
      if (!document.hidden) load();
    }, REFRESH_MS);
  }

  document.addEventListener("visibilitychange", function () {
    if (!document.hidden) {
      load();
      schedule();
    }
  });
  setInterval(renderStatus, 10 * 1000);

  load();
  schedule();
})();
