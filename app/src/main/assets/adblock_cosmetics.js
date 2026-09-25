(function () {
  'use strict';
  var styleId = '__pw_adblock_cosmetic_rules';

  window.__pwApplyAdFilters = function (selectors) {
    if (!Array.isArray(selectors)) return;
    var style = document.getElementById(styleId);
    if (!style) {
      style = document.createElement('style');
      style.id = styleId;
      (document.head || document.documentElement).appendChild(style);
    }
    style.textContent = selectors
      .filter(function (selector) {
        return typeof selector === 'string' &&
          selector.length > 0 &&
          selector.length < 1200 &&
          selector.indexOf('{') === -1 &&
          selector.indexOf('}') === -1;
      })
      .map(function (selector) {
        return selector + '{display:none!important;visibility:hidden!important}';
      })
      .join('\n');
  };
})();