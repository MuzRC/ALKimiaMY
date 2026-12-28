(function (global) {
  'use strict';

  var UI_ICONS = {
    menu: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round"><line x1="4" y1="6" x2="20" y2="6"/><line x1="4" y1="12" x2="20" y2="12"/><line x1="4" y1="18" x2="20" y2="18"/></svg>',
    collection: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M4 5.5A2.5 2.5 0 0 1 6.5 3H20v17H6.5A2.5 2.5 0 0 0 4 22V5.5z"/><path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20"/></svg>',
    hint: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M9 18h6"/><path d="M10 22h4"/><path d="M12 2a7 7 0 0 0-4 12.7c.7.5 1 1.2 1 2.3h6c0-1.1.3-1.8 1-2.3A7 7 0 0 0 12 2z"/></svg>',
    tidy: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/></svg>',
    sweep: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M19 3L11 11"/><path d="M8 10l6 6-4 5-7-4 5-7z"/><path d="M14 14l2 2"/></svg>',
    soundOn: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><path d="M15.5 8.5a5 5 0 0 1 0 7"/><path d="M19 5a9.5 9.5 0 0 1 0 14"/></svg>',
    soundOff: '<svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5"/><line x1="22" y1="9" x2="16" y2="15"/><line x1="16" y1="9" x2="22" y2="15"/></svg>',
    trash: '<svg viewBox="0 0 24 24" width="21" height="21" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polyline points="3 6 5 6 21 6"/><path d="M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6"/><path d="M10 11v6"/><path d="M14 11v6"/><path d="M9 6V4a1 1 0 0 1 1-1h4a1 1 0 0 1 1 1v2"/></svg>'
  };

  var TIER_PALETTES = {
    0: { outer: '#64748B', inner: '#334155', rim: '#94A3B8', ribbon: '#475569', glow: 'none' },
    1: { outer: '#D97706', inner: '#92400E', rim: '#FCD34D', ribbon: '#B45309', glow: '#D97706' },
    2: { outer: '#CBD5E1', inner: '#64748B', rim: '#F8FAFC', ribbon: '#475569', glow: '#CBD5E1' },
    3: { outer: '#FBBF24', inner: '#B45309', rim: '#FEF08A', ribbon: '#DC2626', glow: '#FBBF24' },
    4: { outer: '#38BDF8', inner: '#0369A1', rim: '#E0F2FE', ribbon: '#0284C7', glow: '#38BDF8' },
    5: { outer: '#A855F7', inner: '#4C1D95', rim: '#FDE047', ribbon: '#7C3AED', glow: '#C084FC' }
  };

  var medalSvgSeq = 0;

  function renderMedalSvg(claimedTier, iconEmoji, isReady) {
    medalSvgSeq += 1;
    var tier = Math.max(0, Math.min(5, Number(claimedTier) || 0));
    var p = TIER_PALETTES[tier];
    var gid = 'mg_' + tier + '_' + medalSvgSeq;
    var lockedOpacity = tier === 0 && !isReady ? '0.52' : '1';
    var sparkle = tier >= 3
      ? '<path d="M51 12 L52.5 16 L56.5 17.5 L52.5 19 L51 23 L49.5 19 L45.5 17.5 L49.5 16 Z" fill="' + p.rim + '"/>'
      : '';
    var outerShape = tier >= 4
      ? '<polygon points="32,12 48,20 52,37 42,52 22,52 12,37 16,20" fill="url(#' + gid + ')" stroke="' + p.rim + '" stroke-width="2.4"/>'
      : '<circle cx="32" cy="34" r="20" fill="url(#' + gid + ')" stroke="' + p.rim + '" stroke-width="2.4"/>';

    return (
      '<svg viewBox="0 0 64 64" width="100%" height="100%" opacity="' + lockedOpacity + '">' +
      '<defs><linearGradient id="' + gid + '" x1="0%" y1="0%" x2="100%" y2="100%">' +
      '<stop offset="0%" stop-color="' + p.rim + '"/>' +
      '<stop offset="45%" stop-color="' + p.outer + '"/>' +
      '<stop offset="100%" stop-color="' + p.inner + '"/>' +
      '</linearGradient></defs>' +
      '<path d="M22 4 L30 18 L22 18 L15 6 Z" fill="' + p.ribbon + '"/>' +
      '<path d="M42 4 L34 18 L42 18 L49 6 Z" fill="' + p.ribbon + '"/>' +
      outerShape +
      '<circle cx="32" cy="34" r="14.5" fill="rgba(11,16,32,0.22)" stroke="rgba(255,255,255,0.35)" stroke-width="1"/>' +
      '<text x="32" y="40" text-anchor="middle" font-size="18">' + (iconEmoji || '✨') + '</text>' +
      sparkle +
      '</svg>'
    );
  }

  var CATEGORY_FALLBACK = {
    water: '💧',
    fire: '🔥',
    earth: '🌍',
    wind: '💨',
    life: '🌿',
    human: '🏛️',
    tech: '⚙️',
    cosmic: '⭐',
    misc: '✨'
  };

  function safeEmoji(emoji, category) {
    if (emoji && String(emoji).trim().length > 0) {
      return emoji;
    }
    return CATEGORY_FALLBACK[category] || '✨';
  }

  global.Icons = {
    ui: UI_ICONS,
    renderMedalSvg: renderMedalSvg,
    safeEmoji: safeEmoji
  };
})(window);
