(function () {
  'use strict';

  var host = (window.location.hostname || '').toLowerCase().replace(/\.$/, '');
  if (host !== 'youtube.com' && !/\.youtube\.com$/.test(host)) return;

  var stateKey = '__pwYoutubeAdBlockerV1';
  if (window[stateKey]) {
    window[stateKey].scan();
    return;
  }

  var adSelectors = [
    '#player-ads',
    '#masthead-ad',
    'ytd-ad-slot-renderer',
    'ytd-display-ad-renderer',
    'ytd-promoted-sparkles-web-renderer',
    'ytd-in-feed-ad-layout-renderer',
    'ytd-promoted-video-renderer',
    'ytd-banner-promo-renderer',
    'ytm-promoted-sparkles-web-renderer',
    '.ytp-ad-overlay-container',
    '.ytp-ad-image-overlay',
    '.ytp-ad-text-overlay'
  ];
  var skipSelectors = [
    '.ytp-ad-skip-button:not([disabled])',
    '.ytp-skip-ad-button:not([disabled])',
    '.ytp-ad-skip-button-modern:not([disabled])'
  ];
  var adStartedAt = 0;
  var lastSeekAttemptAt = 0;
  var scanTimer = 0;

  function installStyle() {
    if (document.getElementById(stateKey + '-style')) return;
    var style = document.createElement('style');
    style.id = stateKey + '-style';
    style.textContent = adSelectors.join(',') + '{display:none!important;visibility:hidden!important}';
    (document.head || document.documentElement).appendChild(style);
  }

  function hideAdElements(root) {
    if (!root || !root.querySelectorAll) return;
    for (var i = 0; i < adSelectors.length; i++) {
      var nodes;
      try {
        nodes = root.querySelectorAll(adSelectors[i]);
      } catch (_) {
        continue;
      }
      Array.prototype.forEach.call(nodes, function (node) {
        if (node.style.getPropertyValue('display') !== 'none') {
          node.style.setProperty('display', 'none', 'important');
        }
      });
    }
  }

  function findSkipButton(player) {
    for (var i = 0; i < skipSelectors.length; i++) {
      var button = player.querySelector(skipSelectors[i]);
      if (button && !button.disabled && button.getClientRects().length) return button;
    }
    return null;
  }

  function handlePlayerAd() {
    var player = document.getElementById('movie_player') ||
      document.querySelector('.html5-video-player') ||
      document.querySelector('ytd-player');
    if (!player) {
      adStartedAt = 0;
      return;
    }

    var video = player.querySelector('video');
    var skipButton = findSkipButton(player);
    var playerClasses = player.classList;
    var videoClasses = video && video.classList;
    var adShowing =
      !!skipButton ||
      !!(playerClasses &&
        (playerClasses.contains('ad-showing') || playerClasses.contains('ad-interrupting'))) ||
      !!(videoClasses &&
        (videoClasses.contains('ad-showing') || videoClasses.contains('ad-interrupting')));

    if (!adShowing) {
      adStartedAt = 0;
      return;
    }

    var now = Date.now();
    if (!adStartedAt) adStartedAt = now;
    if (skipButton) {
      try {
        skipButton.click();
        return;
      } catch (_) {}
    }

    // YouTube marks the active player with ad-showing while the ad is playing.
    // Only seek the current ad video, never a normal video or googlevideo request.
    if (!video || now - adStartedAt < 700 || now - lastSeekAttemptAt < 900) return;
    var duration = video.duration;
    if (!isFinite(duration) || duration <= 0 || duration > 300) return;
    if (video.currentTime < duration - 0.2) {
      try {
        video.currentTime = Math.max(0, duration - 0.1);
        lastSeekAttemptAt = now;
      } catch (_) {}
    }
  }

  function scan() {
    installStyle();
    hideAdElements(document);
    handlePlayerAd();
  }

  function scheduleScan() {
    if (scanTimer) return;
    scanTimer = window.setTimeout(function () {
      scanTimer = 0;
      scan();
    }, 80);
  }

  window[stateKey] = { scan: scan };
  scan();

  if (document.documentElement && window.MutationObserver) {
    var observer = new MutationObserver(scheduleScan);
    observer.observe(document.documentElement, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['class']
    });
  }

  document.addEventListener('yt-navigate-finish', scheduleScan, true);
  window.addEventListener('popstate', scheduleScan, true);
  window.setInterval(handlePlayerAd, 300);
})();