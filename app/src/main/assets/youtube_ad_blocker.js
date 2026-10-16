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
    'ytd-promoted-sparkles-text-search-renderer',
    'ytd-in-feed-ad-layout-renderer',
    'ytd-promoted-video-renderer',
    'ytd-banner-promo-renderer',
    'ytd-action-companion-ad-renderer',
    'ytd-companion-slot-renderer',
    'ytm-promoted-sparkles-web-renderer',
    '.video-ads.ytp-ad-module',
    '.ytp-ad-overlay-container',
    '.ytp-ad-overlay-slot',
    '.ytp-ad-player-overlay',
    '.ytp-ad-image-overlay',
    '.ytp-ad-text-overlay'
  ];
  var skipSelectors = [
    '.ytp-ad-skip-button-slot button:not([disabled])',
    'button.ytp-ad-skip-button:not([disabled])',
    'button.ytp-skip-ad-button:not([disabled])',
    'button.ytp-ad-skip-button-modern:not([disabled])',
    'button[aria-label^="Skip ad"]:not([disabled])',
    'button[aria-label^="Skip Ads"]:not([disabled])'
  ];
  var adStartedAt = 0;
  var lastSeekAttemptAt = 0;
  var lastNativeSkipAttemptAt = 0;
  var scanTimer = 0;

  function installStyle() {
    if (document.getElementById(stateKey + '-style')) return;
    var style = document.createElement('style');
    style.id = stateKey + '-style';
    style.textContent = adSelectors.join(',') + '{display:none!important;visibility:hidden!important}';
    (document.head || document.documentElement).appendChild(style);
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

    // The player may expose its own skip method before the button is painted.
    if (typeof player.skipAd === 'function' && now - lastNativeSkipAttemptAt >= 500) {
      lastNativeSkipAttemptAt = now;
      try {
        player.skipAd();
        var stillMarkedAsAd =
          player.classList.contains('ad-showing') ||
          player.classList.contains('ad-interrupting') ||
          !!(video && (video.classList.contains('ad-showing') ||
            video.classList.contains('ad-interrupting')));
        if (!stillMarkedAsAd) {
          adStartedAt = 0;
          return;
        }
      } catch (_) {}
    }

    // YouTube marks the active player with ad-showing while the ad is playing.
    // Only seek the current ad video, never a normal video or googlevideo request.
    if (!video || now - adStartedAt < 700 || now - lastSeekAttemptAt < 900) return;
    var duration = video.duration;
    if (!isFinite(duration) || duration <= 0 || duration > 300) return;
    if (video.currentTime < duration - 0.2) {
      try {
        var targetTime = Math.max(0, duration - 0.1);
        if (typeof player.seekTo === 'function') player.seekTo(targetTime, true);
        video.currentTime = targetTime;
        lastSeekAttemptAt = now;
      } catch (_) {}
    }
  }

  function scan() {
    installStyle();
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