(function () {
  var root = document.documentElement, $ = function (s) { return document.querySelectorAll(s) };
  document.getElementById('lang').onclick = function () {
    root.lang = root.lang === 'ru' ? 'en' : 'ru';
    try { localStorage.setItem('lang', root.lang) } catch (e) { }
  };
  var toast = document.getElementById('toast'), timer;
  function say(s) { toast.textContent = s; toast.className = 'on'; clearTimeout(timer); timer = setTimeout(function () { toast.className = '' }, 2200) }
  $('.share').forEach(function (b) {
    b.onclick = function () {
      var url = b.dataset.url, ru = root.lang === 'ru';
      if (navigator.share) { navigator.share({ url: url }).catch(function () { }); return }
      navigator.clipboard.writeText(url).then(function () { say(ru ? 'Ссылка скопирована' : 'Link copied') }, function () { window.prompt(ru ? 'Скопируйте ссылку' : 'Copy the link', url) });
    };
  });
  if (!/Android/.test(navigator.userAgent)) $('.android').forEach(function (a) { a.remove() });
  var zoom = document.getElementById('zoom');
  if (zoom) {
    $('.shot').forEach(function (b) { b.onclick = function () { zoom.firstElementChild.src = b.firstElementChild.src; zoom.showModal() } });
    zoom.onclick = function () { zoom.close() };
  }
  // Свежие версии с GitHub; если лимит API исчерпан, остаются вшитые при сборке
  function nums(s) { return (s.match(/\d+/g) || []).map(Number) }
  function newer(a, b) { a = nums(a); b = nums(b); for (var i = 0; i < Math.max(a.length, b.length); i++) { var d = (a[i] || 0) - (b[i] || 0); if (d) return d > 0 } return false }
  var repos = {};
  $('[data-app]').forEach(function (e) { var a = window.APPS[e.dataset.app]; (repos[a.repo] = repos[a.repo] || {})[e.dataset.app] = a });
  Object.keys(repos).forEach(function (repo) {
    fetch('https://api.github.com/repos/' + repo + '/releases?per_page=100').then(function (r) { if (!r.ok) throw 0; return r.json() }).then(function (list) {
      Object.keys(repos[repo]).forEach(function (id) {
        var a = repos[repo][id], best;
        list.forEach(function (r) {
          if (r.draft || r.prerelease || r.tag_name.indexOf(a.prefix)) return;
          var f = r.assets.find(function (x) { return x.name === a.asset }), v = r.tag_name.slice(a.prefix.length).replace(/^v/, '');
          if (f && (!best || newer(v, best.v))) best = { v: v, f: f, d: r.published_at.slice(0, 10) };
        });
        if (!best) return;
        $('[data-app="' + id + '"]').forEach(function (e) {
          if (e.tagName === 'A') { e.href = best.f.browser_download_url; e.querySelector('small').hidden = false; e.querySelector('.ver').textContent = best.v; e.querySelector('.mb').textContent = (best.f.size / 1048576).toFixed(1) }
          else e.textContent = e.className === 'ver' ? best.v : best.d;
        });
      });
    }).catch(function () { });
  });
})();
