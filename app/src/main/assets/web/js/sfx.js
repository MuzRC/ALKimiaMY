(function (global) {
  'use strict';

  var ctx = null;
  var masterGain = null;
  var compressor = null;
  var roomDelay = null;
  var roomFeedback = null;
  var roomWet = null;
  var noiseBuffer = null;
  var enabled = true;

  function ensureContext() {
    if (!enabled) return null;
    if (!ctx) {
      var AudioCtx = global.AudioContext || global.webkitAudioContext;
      if (!AudioCtx) return null;
      try {
        ctx = new AudioCtx();
        compressor = ctx.createDynamicsCompressor();
        compressor.threshold.value = -16;
        compressor.knee.value = 18;
        compressor.ratio.value = 4;
        compressor.attack.value = 0.005;
        compressor.release.value = 0.14;

        masterGain = ctx.createGain();
        masterGain.gain.value = 0.72;

        // Subtle synthetic studio room space
        roomDelay = ctx.createDelay(0.25);
        roomDelay.delayTime.value = 0.055;
        roomFeedback = ctx.createGain();
        roomFeedback.gain.value = 0.22;
        roomWet = ctx.createGain();
        roomWet.gain.value = 0.16;

        compressor.connect(masterGain);
        compressor.connect(roomDelay);
        roomDelay.connect(roomFeedback);
        roomFeedback.connect(roomDelay);
        roomDelay.connect(roomWet);
        roomWet.connect(masterGain);
        masterGain.connect(ctx.destination);

        // Precompute reusable 0.6s filtered noise buffer for tactile foley
        var len = Math.floor(ctx.sampleRate * 0.6);
        noiseBuffer = ctx.createBuffer(1, len, ctx.sampleRate);
        var data = noiseBuffer.getChannelData(0);
        for (var i = 0; i < len; i++) {
          data[i] = Math.random() * 2 - 1;
        }
      } catch (_e) {
        ctx = null;
        return null;
      }
    }
    if (ctx.state === 'suspended') {
      try {
        ctx.resume();
      } catch (_e2) {
        // Ignore resume rejection
      }
    }
    return ctx;
  }

  function jitter(baseFreq, pct) {
    var spread = pct || 0.045;
    return baseFreq * (1 + (Math.random() * 2 - 1) * spread);
  }

  function playTone(opts) {
    var c = ensureContext();
    if (!c) return;
    var now = c.currentTime + (opts.delay || 0);
    var osc = c.createOscillator();
    var gain = c.createGain();
    var filter = c.createBiquadFilter();

    osc.type = opts.type || 'sine';
    osc.frequency.setValueAtTime(opts.freq, now);
    if (opts.endFreq) {
      osc.frequency.exponentialRampToValueAtTime(Math.max(20, opts.endFreq), now + opts.dur);
    }

    filter.type = opts.filterType || 'lowpass';
    filter.frequency.setValueAtTime(opts.cutoff || 3600, now);
    filter.Q.value = opts.q || 1.0;

    var peak = opts.gain || 0.2;
    var attack = opts.attack || 0.008;
    gain.gain.setValueAtTime(0.0001, now);
    gain.gain.linearRampToValueAtTime(peak, now + attack);
    gain.gain.exponentialRampToValueAtTime(0.0001, now + opts.dur);

    osc.connect(filter);
    filter.connect(gain);
    gain.connect(compressor);

    osc.start(now);
    osc.stop(now + opts.dur + 0.02);
  }

  function playNoiseBurst(opts) {
    var c = ensureContext();
    if (!c || !noiseBuffer) return;
    var now = c.currentTime + (opts.delay || 0);
    var src = c.createBufferSource();
    src.buffer = noiseBuffer;

    var filter = c.createBiquadFilter();
    filter.type = opts.filterType || 'bandpass';
    filter.frequency.setValueAtTime(opts.freq || 1200, now);
    if (opts.endFreq) {
      filter.frequency.exponentialRampToValueAtTime(Math.max(60, opts.endFreq), now + opts.dur);
    }
    filter.Q.value = opts.q || 2.0;

    var gain = c.createGain();
    var peak = opts.gain || 0.14;
    gain.gain.setValueAtTime(0.0001, now);
    gain.gain.linearRampToValueAtTime(peak, now + (opts.attack || 0.006));
    gain.gain.exponentialRampToValueAtTime(0.0001, now + opts.dur);

    src.connect(filter);
    filter.connect(gain);
    gain.connect(compressor);

    src.start(now);
    src.stop(now + opts.dur + 0.02);
  }

  var SFX = {
    unlock: function () {
      ensureContext();
    },

    setEnabled: function (flag) {
      enabled = Boolean(flag);
    },

    // Tactile glass/wood card lift
    pickup: function () {
      playNoiseBurst({ freq: jitter(2200, 0.06), dur: 0.032, gain: 0.09, q: 2.8 });
      playTone({ type: 'triangle', freq: jitter(340, 0.05), endFreq: 490, dur: 0.065, gain: 0.14, cutoff: 1800 });
    },

    // Soft wooden placement thud
    drop: function () {
      playNoiseBurst({ freq: jitter(900, 0.06), dur: 0.04, gain: 0.08, q: 1.8 });
      playTone({ type: 'sine', freq: jitter(220, 0.05), endFreq: 140, dur: 0.07, gain: 0.13, cutoff: 1200 });
    },

    // Subtle UI click
    tap: function () {
      playTone({ type: 'triangle', freq: jitter(580, 0.04), endFreq: 420, dur: 0.04, gain: 0.09, cutoff: 2000 });
    },

    // Category-aware craft merge
    merge: function (category) {
      var cat = category || 'misc';
      if (cat === 'water') {
        playTone({ type: 'sine', freq: jitter(420), endFreq: 780, dur: 0.14, gain: 0.22 });
        playTone({ type: 'sine', freq: jitter(840), endFreq: 1120, dur: 0.11, delay: 0.04, gain: 0.12 });
        playNoiseBurst({ freq: 1800, endFreq: 3200, dur: 0.08, gain: 0.07, q: 3.5 });
      } else if (cat === 'fire') {
        playNoiseBurst({ freq: 520, endFreq: 1700, dur: 0.18, gain: 0.18, q: 1.4 });
        playTone({ type: 'triangle', freq: jitter(190), endFreq: 310, dur: 0.16, gain: 0.2, cutoff: 1400 });
      } else if (cat === 'earth') {
        playTone({ type: 'triangle', freq: jitter(240), endFreq: 180, dur: 0.14, gain: 0.24, cutoff: 900 });
        playTone({ type: 'sine', freq: jitter(360), endFreq: 320, dur: 0.12, delay: 0.03, gain: 0.14, cutoff: 1200 });
      } else if (cat === 'wind') {
        playNoiseBurst({ freq: 1100, endFreq: 2600, dur: 0.22, gain: 0.13, q: 3.2 });
        playTone({ type: 'sine', freq: jitter(640), endFreq: 780, dur: 0.18, gain: 0.14 });
      } else if (cat === 'life') {
        playTone({ type: 'triangle', freq: jitter(392), endFreq: 523, dur: 0.15, gain: 0.18, cutoff: 2200 });
        playTone({ type: 'sine', freq: jitter(587), dur: 0.18, delay: 0.045, gain: 0.14 });
      } else if (cat === 'tech') {
        playTone({ type: 'sine', freq: jitter(520), endFreq: 740, dur: 0.09, gain: 0.16 });
        playTone({ type: 'triangle', freq: jitter(880), endFreq: 1040, dur: 0.1, delay: 0.045, gain: 0.12, cutoff: 2800 });
      } else if (cat === 'cosmic') {
        playTone({ type: 'sine', freq: jitter(440), dur: 0.28, gain: 0.17 });
        playTone({ type: 'sine', freq: jitter(660), dur: 0.26, delay: 0.03, gain: 0.14 });
        playTone({ type: 'triangle', freq: jitter(990), dur: 0.24, delay: 0.06, gain: 0.09, cutoff: 3200 });
      } else {
        playTone({ type: 'triangle', freq: jitter(360), endFreq: 540, dur: 0.13, gain: 0.18, cutoff: 2000 });
        playTone({ type: 'sine', freq: jitter(540), dur: 0.14, delay: 0.04, gain: 0.13 });
      }
    },

    // Grand mystical chord on unlocking one of the 6 Secret Recipes
    secretDiscovery: function () {
      var notes = [392, 493.88, 587.33, 783.99, 987.77, 1174.66];
      for (var i = 0; i < notes.length; i++) {
        playTone({
          type: i % 2 === 0 ? 'triangle' : 'sine',
          freq: jitter(notes[i], 0.012),
          dur: 0.45 + i * 0.07,
          delay: i * 0.075,
          gain: 0.16 - i * 0.01,
          cutoff: 4200
        });
      }
      playNoiseBurst({ freq: 2200, endFreq: 4800, dur: 0.3, delay: 0.1, gain: 0.08, q: 3.5 });
    },

    // Warm harmonic chord on new element discovery
    discovery: function (isAiFirst) {
      var notes = isAiFirst ? [523.25, 659.25, 783.99, 1046.5] : [440, 554.37, 659.25, 880];
      for (var i = 0; i < notes.length; i++) {
        playTone({
          type: i === notes.length - 1 ? 'triangle' : 'sine',
          freq: jitter(notes[i], 0.015),
          dur: 0.34 + i * 0.04,
          delay: i * 0.055,
          gain: 0.15 - i * 0.015,
          cutoff: 3200
        });
      }
      playNoiseBurst({ freq: 2800, endFreq: 4200, dur: 0.14, delay: 0.06, gain: 0.06, q: 4.0 });
    },

    // Escalating metal promotion fanfare (tiers 1..5)
    medalClaim: function (tier) {
      var t = Math.max(1, Math.min(5, Number(tier) || 1));
      var base = [392, 440, 523.25, 587.33, 659.25][t - 1];
      var ratios = t >= 4 ? [1, 1.25, 1.5, 2.0, 2.5] : [1, 1.25, 1.5, 2.0];
      for (var i = 0; i < ratios.length; i++) {
        playTone({
          type: i % 2 === 0 ? 'triangle' : 'sine',
          freq: base * ratios[i],
          dur: 0.32 + i * 0.06,
          delay: i * 0.065,
          gain: 0.17,
          cutoff: 3800
        });
      }
      playNoiseBurst({ freq: 2400, endFreq: 4800, dur: 0.18, delay: 0.08, gain: 0.07, q: 3.5 });
    },

    // Soft brush whoosh on workbench sweep
    sweep: function () {
      playNoiseBurst({ freq: 1800, endFreq: 420, dur: 0.24, gain: 0.18, q: 1.6 });
      playTone({ type: 'sine', freq: 380, endFreq: 160, dur: 0.16, gain: 0.1 });
    },

    // Soft dull rejection thud
    error: function () {
      playTone({ type: 'triangle', freq: 175, endFreq: 120, dur: 0.12, gain: 0.18, cutoff: 700 });
      playTone({ type: 'sine', freq: 135, endFreq: 95, dur: 0.14, delay: 0.05, gain: 0.14, cutoff: 600 });
    }
  };

  // Unlock Web Audio context automatically on first touch (Android 8 requirement)
  document.addEventListener('pointerdown', function () { SFX.unlock(); }, { once: true, passive: true });
  document.addEventListener('touchstart', function () { SFX.unlock(); }, { once: true, passive: true });

  global.SFX = SFX;
})(window);
