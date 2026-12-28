(function (global) {
  'use strict';

  var CATEGORY_COLORS = {
    water:  [0x2563eb, 0x38bdf8, 0x93c5fd],
    fire:   [0xea580c, 0xf97316, 0xfbbf24],
    earth:  [0xa16207, 0xca8a04, 0x4ade80],
    wind:   [0x0891b2, 0x22d3ee, 0xbae6fd],
    life:   [0x16a34a, 0x4ade80, 0xfde047],
    human:  [0x7c3aed, 0xa78bfa, 0xf472b6],
    tech:   [0x0284c7, 0x38bdf8, 0x2dd4bf],
    cosmic: [0x9333ea, 0xc084fc, 0xfbbf24],
    misc:   [0x64748b, 0x94a3b8, 0x38bdf8]
  };

  var MEDAL_COLORS = {
    1: [0xd97706, 0xb45309, 0xfcd34d], // Bronze
    2: [0xcbd5e1, 0x94a3b8, 0xf8fafc], // Silver
    3: [0xfbbf24, 0xf59e0b, 0xfef08a], // Gold
    4: [0x38bdf8, 0x0ea5e9, 0xe0f2fe], // Platinum
    5: [0xa855f7, 0xc084fc, 0xfde047]  // Mythic
  };

  var state = {
    canvas: null,
    mode: 'none', // 'webgl' | '2d' | 'none'
    theme: 'light',
    quality: 'smooth', // 'smooth' | 'high' | 'fallback2d'
    paused: false,
    width: 320,
    height: 320,
    pixelRatio: 1,

    // Camera / parallax state
    pointerTargetX: 0,
    pointerTargetY: 0,
    pointerX: 0,
    pointerY: 0,

    // On-demand render pacing
    rafId: 0,
    lastFrameMs: 0,
    activeUntilMs: 0,

    // Simulation arrays (shared by WebGL and 2D fallback)
    nodes: [],
    particles: [],
    maxParticles: 120,
    maxLinks: 110,

    // Three.js objects (WebGL mode)
    renderer: null,
    scene: null,
    camera: null,
    nodePoints: null,
    nodeGeo: null,
    nodeMat: null,
    linkLines: null,
    linkGeo: null,
    linkMat: null,
    burstPoints: null,
    burstGeo: null,
    burstMat: null,

    // Canvas 2D context (fallback mode)
    ctx2d: null
  };

  function hexToRgb(hex) {
    return {
      r: ((hex >> 16) & 255) / 255,
      g: ((hex >> 8) & 255) / 255,
      b: (hex & 255) / 255
    };
  }

  function hexToCss(hex, alpha) {
    var r = (hex >> 16) & 255;
    var g = (hex >> 8) & 255;
    var b = hex & 255;
    return 'rgba(' + r + ',' + g + ',' + b + ',' + alpha.toFixed(3) + ')';
  }

  function wake(durationMs) {
    var now = performance.now();
    var target = now + (durationMs || 2400);
    if (target > state.activeUntilMs) state.activeUntilMs = target;
    if (!state.paused && !state.rafId && state.mode !== 'none') {
      state.lastFrameMs = now;
      state.rafId = global.requestAnimationFrame(tick);
    }
  }

  function getQualityProfile() {
    if (state.quality === 'high') {
      return {
        dprCap: 2.0,
        nodeCount: 56,
        maxParticles: 160,
        maxLinks: 140,
        linkDist: 2.8,
        idleStepMs: 36
      };
    }
    if (state.quality === 'fallback2d') {
      return {
        dprCap: 1.5,
        nodeCount: 34,
        maxParticles: 90,
        maxLinks: 80,
        linkDist: 2.6,
        idleStepMs: 55
      };
    }
    // smooth (default balanced for Android 8 & Snapdragon 680)
    return {
      dprCap: 1.5,
      nodeCount: 38,
      maxParticles: 100,
      maxLinks: 95,
      linkDist: 2.65,
      idleStepMs: 50
    };
  }

  function buildNodes(count) {
    var list = [];
    for (var i = 0; i < count; i++) {
      list.push({
        x: (Math.random() - 0.5) * 14,
        y: (Math.random() - 0.5) * 10,
        z: (Math.random() - 0.5) * 6 - 1.5,
        vx: (Math.random() - 0.5) * 0.28,
        vy: (Math.random() - 0.5) * 0.22,
        vz: (Math.random() - 0.5) * 0.14,
        phase: Math.random() * Math.PI * 2,
        tintIdx: i % 3
      });
    }
    state.nodes = list;
  }

  function getThemeNodeColors() {
    if (state.theme === 'dark') {
      return [0x38bdf8, 0x818cf8, 0xfbbf24];
    }
    return [0x64748b, 0x3b82f6, 0x0ea5e9];
  }

  function replaceCanvasElement() {
    if (!state.canvas || !state.canvas.parentNode) return state.canvas;
    var fresh = document.createElement('canvas');
    fresh.id = state.canvas.id;
    fresh.className = state.canvas.className;
    state.canvas.parentNode.replaceChild(fresh, state.canvas);
    state.canvas = fresh;
    return fresh;
  }

  function teardownRenderer() {
    if (state.rafId) {
      global.cancelAnimationFrame(state.rafId);
      state.rafId = 0;
    }
    if (state.renderer) {
      try {
        if (state.nodeGeo) state.nodeGeo.dispose();
        if (state.nodeMat) state.nodeMat.dispose();
        if (state.linkGeo) state.linkGeo.dispose();
        if (state.linkMat) state.linkMat.dispose();
        if (state.burstGeo) state.burstGeo.dispose();
        if (state.burstMat) state.burstMat.dispose();
        state.renderer.dispose();
      } catch (_e) {
        // Ignore dispose failure
      }
    }
    state.renderer = null;
    state.scene = null;
    state.camera = null;
    state.nodePoints = null;
    state.linkLines = null;
    state.burstPoints = null;
    state.ctx2d = null;
    state.mode = 'none';
  }

  function initWebGL(profile) {
    var THREE = global.THREE;
    if (!THREE || !THREE.WebGLRenderer) return false;

    try {
      var canvas = state.canvas;
      var renderer = new THREE.WebGLRenderer({
        canvas: canvas,
        alpha: true,
        antialias: state.quality === 'high',
        powerPreference: 'low-power'
      });

      var dpr = Math.min(global.devicePixelRatio || 1, profile.dprCap);
      state.pixelRatio = dpr;
      renderer.setPixelRatio(dpr);
      renderer.setClearColor(0x000000, 0);

      var rect = canvas.getBoundingClientRect();
      state.width = Math.max(1, Math.floor(rect.width || 320));
      state.height = Math.max(1, Math.floor(rect.height || 320));
      renderer.setSize(state.width, state.height, false);

      var scene = new THREE.Scene();
      var camera = new THREE.PerspectiveCamera(48, state.width / state.height, 0.1, 100);
      camera.position.set(0, 0, 10.5);
      camera.lookAt(0, 0, 0);

      // Constellation nodes
      var nodePositions = new Float32Array(profile.nodeCount * 3);
      var nodeColors = new Float32Array(profile.nodeCount * 3);
      var nodeGeo = new THREE.BufferGeometry();
      var posAttr = new THREE.BufferAttribute(nodePositions, 3).setUsage(THREE.DynamicDrawUsage);
      var colAttr = new THREE.BufferAttribute(nodeColors, 3).setUsage(THREE.DynamicDrawUsage);
      nodeGeo.setAttribute('position', posAttr);
      nodeGeo.setAttribute('color', colAttr);

      var nodeMat = new THREE.PointsMaterial({
        size: state.quality === 'high' ? 0.24 : 0.22,
        vertexColors: true,
        transparent: true,
        opacity: state.theme === 'dark' ? 0.78 : 0.42,
        depthWrite: false,
        blending: state.theme === 'dark' ? THREE.AdditiveBlending : THREE.NormalBlending,
        sizeAttenuation: true
      });
      var nodePoints = new THREE.Points(nodeGeo, nodeMat);
      scene.add(nodePoints);

      // Constellation connecting lines
      var linkPositions = new Float32Array(profile.maxLinks * 2 * 3);
      var linkGeo = new THREE.BufferGeometry();
      linkGeo.setAttribute('position', new THREE.BufferAttribute(linkPositions, 3).setUsage(THREE.DynamicDrawUsage));
      linkGeo.setDrawRange(0, 0);

      var linkMat = new THREE.LineBasicMaterial({
        color: state.theme === 'dark' ? 0x38bdf8 : 0x94a3b8,
        transparent: true,
        opacity: state.theme === 'dark' ? 0.18 : 0.22,
        depthWrite: false,
        blending: state.theme === 'dark' ? THREE.AdditiveBlending : THREE.NormalBlending
      });
      var linkLines = new THREE.LineSegments(linkGeo, linkMat);
      scene.add(linkLines);

      // Burst / crafting particles
      var burstPositions = new Float32Array(profile.maxParticles * 3);
      var burstColors = new Float32Array(profile.maxParticles * 3);
      var burstGeo = new THREE.BufferGeometry();
      burstGeo.setAttribute('position', new THREE.BufferAttribute(burstPositions, 3).setUsage(THREE.DynamicDrawUsage));
      burstGeo.setAttribute('color', new THREE.BufferAttribute(burstColors, 3).setUsage(THREE.DynamicDrawUsage));
      burstGeo.setDrawRange(0, 0);

      var burstMat = new THREE.PointsMaterial({
        size: state.quality === 'high' ? 0.36 : 0.32,
        vertexColors: true,
        transparent: true,
        opacity: 0.92,
        depthWrite: false,
        blending: state.theme === 'dark' ? THREE.AdditiveBlending : THREE.NormalBlending,
        sizeAttenuation: true
      });
      var burstPoints = new THREE.Points(burstGeo, burstMat);
      scene.add(burstPoints);

      canvas.addEventListener('webglcontextlost', function (ev) {
        ev.preventDefault();
        switchTo2DFallback();
      }, false);

      state.renderer = renderer;
      state.scene = scene;
      state.camera = camera;
      state.nodeGeo = nodeGeo;
      state.nodeMat = nodeMat;
      state.nodePoints = nodePoints;
      state.linkGeo = linkGeo;
      state.linkMat = linkMat;
      state.linkLines = linkLines;
      state.burstGeo = burstGeo;
      state.burstMat = burstMat;
      state.burstPoints = burstPoints;
      state.mode = 'webgl';

      syncNodeColorsWebGL();
      return true;
    } catch (_err) {
      teardownRenderer();
      return false;
    }
  }

  function init2D(profile) {
    try {
      var canvas = state.canvas;
      var ctx = canvas.getContext('2d');
      if (!ctx) return false;
      state.ctx2d = ctx;
      state.pixelRatio = Math.min(global.devicePixelRatio || 1, profile.dprCap);
      state.mode = '2d';
      resizeInternal();
      return true;
    } catch (_err) {
      state.mode = 'none';
      return false;
    }
  }

  function switchTo2DFallback() {
    teardownRenderer();
    replaceCanvasElement();
    var profile = getQualityProfile();
    state.maxParticles = profile.maxParticles;
    state.maxLinks = profile.maxLinks;
    if (state.nodes.length !== profile.nodeCount) {
      buildNodes(profile.nodeCount);
    }
    init2D(profile);
    wake(1600);
  }

  function setupPipeline(forceCanvasReset) {
    teardownRenderer();
    if (forceCanvasReset) replaceCanvasElement();

    var profile = getQualityProfile();
    state.maxParticles = profile.maxParticles;
    state.maxLinks = profile.maxLinks;
    buildNodes(profile.nodeCount);
    state.particles.length = 0;

    if (state.quality === 'fallback2d') {
      init2D(profile);
    } else {
      var ok = initWebGL(profile);
      if (!ok) {
        replaceCanvasElement();
        init2D(profile);
      }
    }
    wake(2000);
  }

  function syncNodeColorsWebGL() {
    if (state.mode !== 'webgl' || !state.nodeGeo) return;
    var THREE = global.THREE;
    var palette = getThemeNodeColors();
    var colAttr = state.nodeGeo.getAttribute('color');
    var arr = colAttr.array;
    for (var i = 0; i < state.nodes.length; i++) {
      var rgb = hexToRgb(palette[state.nodes[i].tintIdx % palette.length]);
      arr[i * 3] = rgb.r;
      arr[i * 3 + 1] = rgb.g;
      arr[i * 3 + 2] = rgb.b;
    }
    colAttr.needsUpdate = true;

    if (state.nodeMat) {
      state.nodeMat.opacity = state.theme === 'dark' ? 0.8 : 0.42;
      state.nodeMat.blending = state.theme === 'dark' ? THREE.AdditiveBlending : THREE.NormalBlending;
    }
    if (state.linkMat) {
      state.linkMat.color.set(state.theme === 'dark' ? 0x38bdf8 : 0x94a3b8);
      state.linkMat.opacity = state.theme === 'dark' ? 0.18 : 0.22;
      state.linkMat.blending = state.theme === 'dark' ? THREE.AdditiveBlending : THREE.NormalBlending;
    }
    if (state.burstMat) {
      state.burstMat.blending = state.theme === 'dark' ? THREE.AdditiveBlending : THREE.NormalBlending;
    }
  }

  function resizeInternal() {
    if (!state.canvas) return;
    var rect = state.canvas.getBoundingClientRect();
    var w = Math.max(1, Math.floor(rect.width || 320));
    var h = Math.max(1, Math.floor(rect.height || 320));
    state.width = w;
    state.height = h;

    if (state.mode === 'webgl' && state.renderer && state.camera) {
      state.renderer.setSize(w, h, false);
      state.camera.aspect = w / h;
      state.camera.updateProjectionMatrix();
    } else if (state.mode === '2d' && state.ctx2d) {
      var pw = Math.max(1, Math.floor(w * state.pixelRatio));
      var ph = Math.max(1, Math.floor(h * state.pixelRatio));
      state.canvas.width = pw;
      state.canvas.height = ph;
      state.ctx2d.setTransform(state.pixelRatio, 0, 0, state.pixelRatio, 0, 0);
    }
    wake(600);
  }

  // Convert normalized workbench (0..1, 0..1) into 3D world coordinates on z = 0 plane
  function normToWorld(nx, ny) {
    var aspect = Math.max(0.4, state.width / Math.max(1, state.height));
    var visibleHeight = 2 * Math.tan((48 * Math.PI) / 360) * 10.5;
    var visibleWidth = visibleHeight * aspect;
    return {
      x: (nx - 0.5) * visibleWidth,
      y: -(ny - 0.5) * visibleHeight,
      z: 0.4
    };
  }

  function spawnParticle(p) {
    if (state.particles.length >= state.maxParticles) {
      state.particles.shift();
    }
    state.particles.push(p);
  }

  // -------------------- Update & Render Loop --------------------

  function stepSimulation(dt) {
    // Smooth pointer parallax easing
    state.pointerX += (state.pointerTargetX - state.pointerX) * Math.min(1, dt * 5.0);
    state.pointerY += (state.pointerTargetY - state.pointerY) * Math.min(1, dt * 5.0);

    // Gently drift constellation nodes
    var nodes = state.nodes;
    for (var i = 0; i < nodes.length; i++) {
      var n = nodes[i];
      n.x += n.vx * dt;
      n.y += n.vy * dt;
      n.z += n.vz * dt;
      if (n.x > 7.5 || n.x < -7.5) n.vx = -n.vx;
      if (n.y > 5.4 || n.y < -5.4) n.vy = -n.vy;
      if (n.z > 1.8 || n.z < -4.8) n.vz = -n.vz;
    }

    // Step burst particles
    var parts = state.particles;
    for (var j = parts.length - 1; j >= 0; j--) {
      var pt = parts[j];
      pt.age += dt;
      if (pt.age >= pt.life) {
        parts.splice(j, 1);
        continue;
      }
      if (pt.orbit) {
        pt.angle += pt.angularSpeed * dt;
        pt.radius *= Math.pow(0.86, dt);
        pt.x = pt.cx + Math.cos(pt.angle) * pt.radius;
        pt.y = pt.cy + Math.sin(pt.angle) * pt.radius;
      } else {
        pt.vx *= Math.pow(pt.drag, dt);
        pt.vy *= Math.pow(pt.drag, dt);
        pt.vy += pt.gravity * dt;
        pt.x += pt.vx * dt;
        pt.y += pt.vy * dt;
        pt.z += pt.vz * dt;
      }
    }
  }

  function renderWebGL() {
    var profile = getQualityProfile();
    var nodes = state.nodes;
    var nodePosAttr = state.nodeGeo.getAttribute('position');
    var nArr = nodePosAttr.array;

    for (var i = 0; i < nodes.length; i++) {
      nArr[i * 3] = nodes[i].x;
      nArr[i * 3 + 1] = nodes[i].y;
      nArr[i * 3 + 2] = nodes[i].z;
    }
    nodePosAttr.needsUpdate = true;

    // Build dynamic constellation links within threshold
    var linkPosAttr = state.linkGeo.getAttribute('position');
    var lArr = linkPosAttr.array;
    var maxDistSq = profile.linkDist * profile.linkDist;
    var segCount = 0;

    for (var a = 0; a < nodes.length && segCount < state.maxLinks; a++) {
      for (var b = a + 1; b < nodes.length && segCount < state.maxLinks; b++) {
        var dx = nodes[a].x - nodes[b].x;
        var dy = nodes[a].y - nodes[b].y;
        var dz = nodes[a].z - nodes[b].z;
        if (dx * dx + dy * dy + dz * dz < maxDistSq) {
          var off = segCount * 6;
          lArr[off] = nodes[a].x;
          lArr[off + 1] = nodes[a].y;
          lArr[off + 2] = nodes[a].z;
          lArr[off + 3] = nodes[b].x;
          lArr[off + 4] = nodes[b].y;
          lArr[off + 5] = nodes[b].z;
          segCount++;
        }
      }
    }
    linkPosAttr.needsUpdate = true;
    state.linkGeo.setDrawRange(0, segCount * 2);

    // Upload active burst particles
    var parts = state.particles;
    var bPosAttr = state.burstGeo.getAttribute('position');
    var bColAttr = state.burstGeo.getAttribute('color');
    var bp = bPosAttr.array;
    var bc = bColAttr.array;
    var activeCount = Math.min(parts.length, state.maxParticles);

    for (var p = 0; p < activeCount; p++) {
      var pt = parts[p];
      var fade = Math.max(0, 1 - pt.age / pt.life);
      bp[p * 3] = pt.x;
      bp[p * 3 + 1] = pt.y;
      bp[p * 3 + 2] = pt.z;
      bc[p * 3] = pt.r * fade;
      bc[p * 3 + 1] = pt.g * fade;
      bc[p * 3 + 2] = pt.b * fade;
    }
    bPosAttr.needsUpdate = true;
    bColAttr.needsUpdate = true;
    state.burstGeo.setDrawRange(0, activeCount);

    // Subtle 3D camera parallax
    state.camera.position.set(state.pointerX * 0.7, state.pointerY * 0.5, 10.5);
    state.camera.lookAt(0, 0, 0);
    state.renderer.render(state.scene, state.camera);
  }

  function render2D() {
    var ctx = state.ctx2d;
    if (!ctx) return;
    var w = state.width;
    var h = state.height;
    ctx.clearRect(0, 0, w, h);

    var profile = getQualityProfile();
    var palette = getThemeNodeColors();
    var isDark = state.theme === 'dark';
    var aspect = Math.max(0.4, w / Math.max(1, h));
    var visH = 2 * Math.tan((48 * Math.PI) / 360) * 10.5;
    var visW = visH * aspect;

    function project(wx, wy, wz) {
      var px = wx - state.pointerX * 0.7;
      var py = wy - state.pointerY * 0.5;
      var scale = 10.5 / Math.max(2.0, 10.5 - wz);
      return {
        x: (px * scale / visW + 0.5) * w,
        y: (0.5 - py * scale / visH) * h,
        s: scale
      };
    }

    var nodes = state.nodes;
    var projected = new Array(nodes.length);
    for (var i = 0; i < nodes.length; i++) {
      projected[i] = project(nodes[i].x, nodes[i].y, nodes[i].z);
    }

    // Links
    var maxDistSq = profile.linkDist * profile.linkDist;
    var segCount = 0;
    ctx.lineWidth = 1;
    ctx.strokeStyle = isDark ? 'rgba(56,189,248,0.16)' : 'rgba(148,163,184,0.22)';
    ctx.beginPath();
    for (var a = 0; a < nodes.length && segCount < state.maxLinks; a++) {
      for (var b = a + 1; b < nodes.length && segCount < state.maxLinks; b++) {
        var dx = nodes[a].x - nodes[b].x;
        var dy = nodes[a].y - nodes[b].y;
        var dz = nodes[a].z - nodes[b].z;
        if (dx * dx + dy * dy + dz * dz < maxDistSq) {
          ctx.moveTo(projected[a].x, projected[a].y);
          ctx.lineTo(projected[b].x, projected[b].y);
          segCount++;
        }
      }
    }
    ctx.stroke();

    // Nodes
    for (var n = 0; n < nodes.length; n++) {
      var pr = projected[n];
      var colHex = palette[nodes[n].tintIdx % palette.length];
      ctx.fillStyle = hexToCss(colHex, isDark ? 0.65 : 0.36);
      ctx.beginPath();
      ctx.arc(pr.x, pr.y, Math.max(1.5, 2.6 * pr.s), 0, Math.PI * 2);
      ctx.fill();
    }

    // Burst particles
    var parts = state.particles;
    for (var p = 0; p < parts.length; p++) {
      var pt = parts[p];
      var fade = Math.max(0, 1 - pt.age / pt.life);
      var pp = project(pt.x, pt.y, pt.z);
      var r = Math.max(1.5, (pt.size || 4.2) * fade * pp.s);
      ctx.fillStyle = hexToCss(pt.hex, fade * 0.9);
      ctx.beginPath();
      ctx.arc(pp.x, pp.y, r, 0, Math.PI * 2);
      ctx.fill();
    }
  }

  function tick(now) {
    state.rafId = 0;
    if (state.paused || state.mode === 'none' || document.hidden) return;

    var profile = getQualityProfile();
    var isBusy = state.particles.length > 0 || now < state.activeUntilMs;
    var elapsed = now - state.lastFrameMs;

    if (!isBusy && elapsed < profile.idleStepMs) {
      state.rafId = global.requestAnimationFrame(tick);
      return;
    }

    var dt = Math.min(0.06, Math.max(0.008, elapsed / 1000));
    state.lastFrameMs = now;

    stepSimulation(dt);
    if (state.mode === 'webgl') {
      renderWebGL();
    } else if (state.mode === '2d') {
      render2D();
    }

    state.rafId = global.requestAnimationFrame(tick);
  }

  // -------------------- Public Scene3D API --------------------

  var Scene3D = {
    init: function (canvasEl, config) {
      if (!canvasEl) return;
      state.canvas = canvasEl;
      if (config) {
        if (config.theme) state.theme = config.theme;
        if (config.quality) state.quality = config.quality;
      }
      setupPipeline(false);
      global.addEventListener('resize', resizeInternal, { passive: true });
      document.addEventListener('visibilitychange', function () {
        if (!document.hidden && !state.paused) wake(1200);
      });
    },

    applyConfig: function (config) {
      if (!config) return;
      var prevTheme = state.theme;
      var prevQuality = state.quality;
      if (config.theme) state.theme = config.theme;
      if (config.quality) state.quality = config.quality;

      if (!state.canvas) return;
      if (prevQuality !== state.quality) {
        // Switching between WebGL and 2D requires a fresh canvas context
        var needCanvasReset = (prevQuality === 'fallback2d') !== (state.quality === 'fallback2d');
        setupPipeline(needCanvasReset);
      } else if (prevTheme !== state.theme) {
        syncNodeColorsWebGL();
        wake(1000);
      }
    },

    resize: function () {
      resizeInternal();
    },

    setPaused: function (paused) {
      state.paused = Boolean(paused);
      if (state.paused) {
        if (state.rafId) {
          global.cancelAnimationFrame(state.rafId);
          state.rafId = 0;
        }
      } else {
        wake(1400);
      }
    },

    setPointer: function (nx, ny) {
      state.pointerTargetX = Math.max(-1, Math.min(1, Number(nx) || 0));
      state.pointerTargetY = Math.max(-1, Math.min(1, Number(ny) || 0));
      wake(1800);
    },

    pulseCrafting: function (midX, midY) {
      if (state.mode === 'none') return;
      var origin = normToWorld(midX, midY);
      var cols = [0x38bdf8, 0xfbbf24, 0xc084fc];
      var count = state.quality === 'high' ? 18 : 12;
      for (var i = 0; i < count; i++) {
        var hex = cols[i % cols.length];
        var rgb = hexToRgb(hex);
        var ang = (i / count) * Math.PI * 2;
        spawnParticle({
          orbit: true,
          cx: origin.x,
          cy: origin.y,
          angle: ang,
          angularSpeed: 4.5 + Math.random() * 1.6,
          radius: 0.75 + Math.random() * 0.35,
          x: origin.x + Math.cos(ang) * 0.85,
          y: origin.y + Math.sin(ang) * 0.85,
          z: origin.z,
          vx: 0, vy: 0, vz: 0,
          drag: 1, gravity: 0,
          age: 0,
          life: 0.95 + Math.random() * 0.4,
          size: 4.0,
          hex: hex, r: rgb.r, g: rgb.g, b: rgb.b
        });
      }
      wake(2200);
    },

    streamToCenter: function (slotNormCoords, centerNormCoord) {
      if (state.mode === 'none' || !slotNormCoords || !slotNormCoords.length) return;
      var c = centerNormCoord || { x: 0.5, y: 0.46 };
      var target = normToWorld(c.x, c.y);
      var cols = [0x38bdf8, 0xfbbf24, 0xc084fc];
      for (var i = 0; i < slotNormCoords.length; i++) {
        var s = slotNormCoords[i];
        var src = normToWorld(s.x, s.y);
        var perSlot = state.quality === 'high' ? 5 : 3;
        for (var k = 0; k < perSlot; k++) {
          var hex = cols[(i + k) % cols.length];
          var rgb = hexToRgb(hex);
          var life = 0.45 + k * 0.09;
          spawnParticle({
            orbit: false,
            x: src.x,
            y: src.y,
            z: 0.6,
            vx: (target.x - src.x) / life,
            vy: (target.y - src.y) / life,
            vz: 0,
            drag: 1.0,
            gravity: 0,
            age: 0,
            life: life,
            size: 4.5,
            hex: hex, r: rgb.r, g: rgb.g, b: rgb.b
          });
        }
      }
      wake(2200);
    },

    burstCraft: function (midX, midY, category, isNewDiscovery, isSecret) {
      if (state.mode === 'none') return;
      var origin = normToWorld(midX, midY);
      var palette = isSecret ? [0xa855f7, 0xfbbf24, 0x38bdf8] : (CATEGORY_COLORS[category] || CATEGORY_COLORS.misc);
      var baseCount = state.quality === 'high' ? 34 : 22;
      var count = isSecret ? Math.round(baseCount * 2.2) : (isNewDiscovery ? Math.round(baseCount * 1.45) : baseCount);

      for (var i = 0; i < count; i++) {
        var isGoldSpark = isNewDiscovery && i % 4 === 0;
        var hex = isGoldSpark ? 0xfbbf24 : palette[i % palette.length];
        var rgb = hexToRgb(hex);
        var ang = Math.random() * Math.PI * 2;
        var speed = (isNewDiscovery ? 2.4 : 1.7) + Math.random() * 3.1;
        spawnParticle({
          orbit: false,
          x: origin.x,
          y: origin.y,
          z: origin.z + (Math.random() - 0.5) * 0.4,
          vx: Math.cos(ang) * speed,
          vy: Math.sin(ang) * speed,
          vz: (Math.random() - 0.5) * 2.2,
          drag: 0.18,
          gravity: -0.45,
          age: 0,
          life: (isNewDiscovery ? 0.85 : 0.6) + Math.random() * 0.45,
          size: isNewDiscovery ? 5.2 : 4.2,
          hex: hex, r: rgb.r, g: rgb.g, b: rgb.b
        });
      }
      wake(2600);
    },

    burstMedal: function (tier) {
      if (state.mode === 'none') return;
      var t = Math.max(1, Math.min(5, Number(tier) || 1));
      var palette = MEDAL_COLORS[t] || MEDAL_COLORS[3];
      var origin = normToWorld(0.5, 0.44);
      var count = (state.quality === 'high' ? 42 : 28) + t * 5;

      for (var i = 0; i < count; i++) {
        var hex = palette[i % palette.length];
        var rgb = hexToRgb(hex);
        var ang = Math.random() * Math.PI * 2;
        var speed = 2.0 + Math.random() * (3.2 + t * 0.45);
        spawnParticle({
          orbit: false,
          x: origin.x + (Math.random() - 0.5) * 0.5,
          y: origin.y + (Math.random() - 0.5) * 0.3,
          z: 0.8,
          vx: Math.cos(ang) * speed,
          vy: Math.sin(ang) * speed + 1.4,
          vz: (Math.random() - 0.5) * 2.5,
          drag: 0.25,
          gravity: -2.4,
          age: 0,
          life: 1.0 + Math.random() * 0.65,
          size: 5.5,
          hex: hex, r: rgb.r, g: rgb.g, b: rgb.b
        });
      }
      wake(3000);
    }
  };

  global.Scene3D = Scene3D;
})(window);
