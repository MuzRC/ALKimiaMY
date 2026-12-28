(function (global) {
  'use strict';

  // Pointy-top hexagon angles (Slot 1 at top clockwise to Slot 6)
  var HEX_ANGLES_DEG = [-90, -30, 30, 90, 150, 210];
  var HEX_POLY_POINTS = '50,3 93,26.5 93,73.5 50,97 7,73.5 7,26.5';

  function createHexForgeManager(options) {
    var workbenchEl = options.workbenchEl;
    var stageEl = options.stageEl;
    var outerLayerEl = options.outerLayerEl;
    var linksSvgEl = options.linksSvgEl;
    var centerSlotEl = options.centerSlotEl;
    var centerContentEl = options.centerContentEl;
    var statusTextEl = options.statusTextEl;
    var mixStripBtnEl = options.mixStripBtnEl;
    var dragLayerEl = options.dragLayerEl;
    var trashEl = options.trashEl;

    var state = {
      slots: [null, null, null, null, null, null], // elementId or null
      centerResultId: null,
      centerResultMeta: null, // { source, isNew, isAiFirst, isSecret }
      isMixing: false,
      mixingSeconds: 0,
      mixingTimer: null,
      slotNodes: [],
      slotCentersStage: [], // { x, y } inside stage px
      stageSize: 280,
      saveTimer: null
    };

    function buildChipElement(elementData, extraClass) {
      var el = document.createElement('div');
      var cat = elementData.category || 'misc';
      el.className = 'el-chip cat-' + cat +
        (elementData.isSecret ? ' is-secret' : '') +
        (extraClass ? ' ' + extraClass : '');
      var emojiSpan = document.createElement('span');
      emojiSpan.className = 'chip-emoji';
      emojiSpan.textContent = global.Icons ? global.Icons.safeEmoji(elementData.emoji, cat) : (elementData.emoji || '✨');

      var nameSpan = document.createElement('span');
      nameSpan.className = 'chip-name';
      nameSpan.textContent = elementData.name || elementData.id;

      el.appendChild(emojiSpan);
      el.appendChild(nameSpan);

      if (elementData.isSecret) {
        var sBadge = document.createElement('span');
        sBadge.className = 'chip-star';
        sBadge.textContent = '◆';
        el.appendChild(sBadge);
      } else if (elementData.isFirstDiscovery) {
        var star = document.createElement('span');
        star.className = 'chip-star';
        star.textContent = '★';
        el.appendChild(star);
      }
      return el;
    }

    function createOuterSlotDom(index) {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'hex-node hex-outer empty';
      btn.setAttribute('data-slot-index', String(index));
      btn.setAttribute('aria-label', 'Slot ' + (index + 1));

      btn.innerHTML =
        '<svg class="hex-bg-svg" viewBox="0 0 100 100" aria-hidden="true">' +
        '<polygon class="hex-poly" points="' + HEX_POLY_POINTS + '"/>' +
        '</svg>' +
        '<div class="hex-slot-content"></div>' +
        '<div class="hex-slot-label hidden"></div>';

      attachOuterSlotPointer(btn, index);
      return btn;
    }

    function initDom() {
      outerLayerEl.innerHTML = '';
      state.slotNodes = [];
      for (var i = 0; i < 6; i++) {
        var node = createOuterSlotDom(i);
        outerLayerEl.appendChild(node);
        state.slotNodes.push(node);
      }

      // Allow dragging Center Result onto any outer slot for fast chaining,
      // OR tapping Center Hexagon to trigger MIX!
      attachCenterPointer();
      if (mixStripBtnEl) {
        mixStripBtnEl.addEventListener('click', function () {
          if (state.isMixing) return;
          if (getFilledIds().length >= 2 && options.onTriggerMix) {
            options.onTriggerMix();
          }
        });
      }

      layout();
      renderAll();
    }

    function layout() {
      var wbRect = workbenchEl.getBoundingClientRect();
      // Reserve room for top padding, bottom status strip & floating toolbars
      var availW = Math.max(220, wbRect.width - 20);
      var availH = Math.max(210, wbRect.height - 122);
      var size = Math.max(220, Math.min(340, Math.min(availW, availH)));
      state.stageSize = Math.floor(size);

      stageEl.style.width = state.stageSize + 'px';
      stageEl.style.height = state.stageSize + 'px';
      linksSvgEl.setAttribute('viewBox', '0 0 ' + state.stageSize + ' ' + state.stageSize);

      var cx = state.stageSize / 2;
      var cy = state.stageSize / 2;
      var outerSize = Math.round(state.stageSize * 0.235);
      var centerSize = Math.round(state.stageSize * 0.31);
      var ringRadius = Math.round(state.stageSize * 0.365);

      centerSlotEl.style.left = cx + 'px';
      centerSlotEl.style.top = cy + 'px';
      centerSlotEl.style.width = centerSize + 'px';
      centerSlotEl.style.height = centerSize + 'px';

      state.slotCentersStage = [];
      for (var i = 0; i < 6; i++) {
        var rad = (HEX_ANGLES_DEG[i] * Math.PI) / 180;
        var sx = Math.round(cx + Math.cos(rad) * ringRadius);
        var sy = Math.round(cy + Math.sin(rad) * ringRadius);
        state.slotCentersStage.push({ x: sx, y: sy });

        var node = state.slotNodes[i];
        node.style.left = sx + 'px';
        node.style.top = sy + 'px';
        node.style.width = outerSize + 'px';
        node.style.height = outerSize + 'px';
      }

      renderEnergyLinks();
    }

    function getCategoryColorCss(cat) {
      var map = {
        water: '#2563EB',
        fire: '#EA580C',
        earth: '#A16207',
        wind: '#0891B2',
        life: '#16A34A',
        human: '#7C3AED',
        tech: '#0284C7',
        cosmic: '#9333EA',
        misc: '#64748B'
      };
      return map[cat] || map.misc;
    }

    function renderEnergyLinks() {
      var cx = state.stageSize / 2;
      var cy = state.stageSize / 2;
      var html = '';
      for (var i = 0; i < 6; i++) {
        var elId = state.slots[i];
        if (!elId || !state.slotCentersStage[i]) continue;
        var elData = options.getElementById(elId);
        var color = elData && elData.isSecret
          ? '#A855F7'
          : getCategoryColorCss(elData ? elData.category : 'misc');
        var pt = state.slotCentersStage[i];
        html += '<line class="hex-link-line' + (state.isMixing ? ' active-pulse' : '') +
          '" x1="' + pt.x + '" y1="' + pt.y +
          '" x2="' + cx + '" y2="' + cy +
          '" stroke="' + color + '"/>';
      }
      linksSvgEl.innerHTML = html;
    }

    function renderSlot(index) {
      var node = state.slotNodes[index];
      if (!node) return;
      var content = node.querySelector('.hex-slot-content');
      var label = node.querySelector('.hex-slot-label');
      var elId = state.slots[index];
      var elData = elId ? options.getElementById(elId) : null;

      if (!elData) {
        state.slots[index] = null;
        node.className = 'hex-node hex-outer empty';
        content.innerHTML = '<span class="hex-slot-num">' + (index + 1) + '</span>';
        label.classList.add('hidden');
        label.textContent = '';
        return;
      }

      var cat = elData.category || 'misc';
      node.className = 'hex-node hex-outer filled cat-' + cat + (elData.isSecret ? ' secret-glow' : '');
      var emoji = global.Icons ? global.Icons.safeEmoji(elData.emoji, cat) : (elData.emoji || '✨');
      content.innerHTML = '<span class="hex-slot-emoji">' + emoji + '</span>';
      label.textContent = elData.name || elData.id;
      label.classList.remove('hidden');
    }

    function renderCenter() {
      var count = getFilledIds().length;
      centerContentEl.innerHTML = '';

      if (state.isMixing) {
        centerSlotEl.className = 'hex-node hex-center mixing';
        centerContentEl.innerHTML =
          '<span class="hex-center-mixing-label">Mixing</span>' +
          '<span class="hex-center-mixing-label">' + state.mixingSeconds + 's</span>';
        statusTextEl.textContent = 'Forging ' + count + ' elements...';
        mixStripBtnEl.classList.add('hidden');
        return;
      }

      var resData = state.centerResultId ? options.getElementById(state.centerResultId) : null;
      if (resData) {
        var meta = state.centerResultMeta || {};
        var cat = resData.category || 'misc';
        var emoji = global.Icons ? global.Icons.safeEmoji(resData.emoji, cat) : (resData.emoji || '✨');
        centerSlotEl.className = 'hex-node hex-center result cat-' + cat + (resData.isSecret ? ' secret-glow' : '');
        centerContentEl.innerHTML =
          '<span class="hex-center-result-emoji">' + emoji + '</span>' +
          '<span class="hex-center-result-name"></span>';
        centerContentEl.querySelector('.hex-center-result-name').textContent = resData.name;

        var tag = meta.isSecret
          ? 'SECRET! '
          : (meta.isAiFirst ? 'AI ★ ' : (meta.isNew ? 'NEW ' : ''));
        statusTextEl.textContent = tag + emoji + ' ' + resData.name + ' (drag to slot)';
        if (count >= 2) {
          mixStripBtnEl.textContent = 'MIX (' + count + ')';
          mixStripBtnEl.classList.remove('hidden');
        } else {
          mixStripBtnEl.classList.add('hidden');
        }
        return;
      }

      if (count >= 2) {
        centerSlotEl.className = 'hex-node hex-center ready';
        centerContentEl.innerHTML =
          '<span class="hex-center-mix-label">MIX</span>' +
          '<span class="hex-center-mix-sub">' + count + ' / 6</span>';
        statusTextEl.textContent = count + ' elements ready — replace any slot by dragging';
        mixStripBtnEl.classList.add('hidden');
      } else {
        centerSlotEl.className = 'hex-node hex-center idle';
        centerContentEl.innerHTML =
          '<span class="hex-center-hint">' + (count === 1 ? 'Add 1+' : 'Add 2+') + '</span>';
        statusTextEl.textContent = 'Tap or drag 2–6 elements into the ring';
        mixStripBtnEl.classList.add('hidden');
      }
    }

    function renderAll() {
      for (var i = 0; i < 6; i++) renderSlot(i);
      renderEnergyLinks();
      renderCenter();
    }

    function getFilledIds() {
      var out = [];
      for (var i = 0; i < 6; i++) {
        if (state.slots[i]) out.push(state.slots[i]);
      }
      return out;
    }

    function getFilledSlotNormCoords() {
      var wbRect = workbenchEl.getBoundingClientRect();
      var stRect = stageEl.getBoundingClientRect();
      var coords = [];
      if (wbRect.width <= 0 || wbRect.height <= 0) return coords;
      for (var i = 0; i < 6; i++) {
        if (!state.slots[i] || !state.slotCentersStage[i]) continue;
        var sx = stRect.left + state.slotCentersStage[i].x;
        var sy = stRect.top + state.slotCentersStage[i].y;
        coords.push({
          x: (sx - wbRect.left) / wbRect.width,
          y: (sy - wbRect.top) / wbRect.height
        });
      }
      return coords;
    }

    function getCenterNormCoord() {
      var wbRect = workbenchEl.getBoundingClientRect();
      var stRect = stageEl.getBoundingClientRect();
      if (wbRect.width <= 0 || wbRect.height <= 0) return { x: 0.5, y: 0.45 };
      var cx = stRect.left + state.stageSize / 2;
      var cy = stRect.top + state.stageSize / 2;
      return {
        x: (cx - wbRect.left) / wbRect.width,
        y: (cy - wbRect.top) / wbRect.height
      };
    }

    function pulseSlot(index) {
      var node = state.slotNodes[index];
      if (!node) return;
      node.classList.remove('replace-pulse');
      // Force reflow for re-trigger
      void node.offsetWidth;
      node.classList.add('replace-pulse');
    }

    function setSlot(index, elementId, silent) {
      if (index < 0 || index > 5) return false;
      state.slots[index] = elementId || null;
      // Editing outer slots flips center back to ready MIX trigger
      state.centerResultId = null;
      state.centerResultMeta = null;
      renderSlot(index);
      renderEnergyLinks();
      renderCenter();
      if (elementId) pulseSlot(index);
      if (!silent) scheduleAutoSave();
      return true;
    }

    function addToFirstEmptySlot(elementId) {
      for (var i = 0; i < 6; i++) {
        if (!state.slots[i]) {
          setSlot(i, elementId);
          return i;
        }
      }
      return -1;
    }

    function findOuterSlotAt(clientX, clientY) {
      var bestIdx = -1;
      var bestDist = Infinity;
      for (var i = 0; i < 6; i++) {
        var r = state.slotNodes[i].getBoundingClientRect();
        var pad = 12;
        if (
          clientX >= r.left - pad &&
          clientX <= r.right + pad &&
          clientY >= r.top - pad &&
          clientY <= r.bottom + pad
        ) {
          var cx = r.left + r.width / 2;
          var cy = r.top + r.height / 2;
          var d = Math.hypot(clientX - cx, clientY - cy);
          if (d < bestDist) {
            bestDist = d;
            bestIdx = i;
          }
        }
      }
      return bestIdx;
    }

    function isOverElement(el, clientX, clientY, pad) {
      if (!el) return false;
      var r = el.getBoundingClientRect();
      var p = pad || 0;
      return clientX >= r.left - p && clientX <= r.right + p && clientY >= r.top - p && clientY <= r.bottom + p;
    }

    function clearDropHighlights() {
      for (var i = 0; i < 6; i++) {
        state.slotNodes[i].classList.remove('drop-hot');
      }
      if (trashEl) trashEl.classList.remove('trash-hot');
    }

    function showGhost(elementData, clientX, clientY) {
      dragLayerEl.innerHTML = '';
      var ghost = buildChipElement(elementData, 'drag-ghost');
      ghost.style.left = clientX + 'px';
      ghost.style.top = clientY + 'px';
      dragLayerEl.appendChild(ghost);
      return ghost;
    }

    function moveGhost(ghost, clientX, clientY) {
      if (!ghost) return;
      ghost.style.left = clientX + 'px';
      ghost.style.top = clientY + 'px';
    }

    function notifyParallax(clientX, clientY) {
      if (global.Scene3D && typeof global.Scene3D.setPointer === 'function') {
        var b = workbenchEl.getBoundingClientRect();
        if (b.width > 0 && b.height > 0) {
          var nx = ((clientX - b.left) / b.width) * 2 - 1;
          var ny = -(((clientY - b.top) / b.height) * 2 - 1);
          global.Scene3D.setPointer(nx, ny);
        }
      }
    }

    function attachDrawerChipDrag(chipNode, elementData) {
      chipNode.addEventListener('pointerdown', function (ev) {
        if (ev.button && ev.button !== 0) return;
        if (state.isMixing) return;
        var startX = ev.clientX;
        var startY = ev.clientY;
        var dragging = false;
        var cancelledByScroll = false;
        var ghost = null;

        function onMove(moveEv) {
          if (cancelledByScroll) return;
          var dx = moveEv.clientX - startX;
          var dy = moveEv.clientY - startY;
          if (!dragging) {
            if (Math.hypot(dx, dy) < 10) return;
            var wb = workbenchEl.getBoundingClientRect();
            var nearForge = moveEv.clientY < wb.bottom + 8 && moveEv.clientX < wb.right + 8;
            var mostlyDown = dy > 10 && Math.abs(dy) > Math.abs(dx) * 1.15;
            if (!nearForge && mostlyDown) {
              cancelledByScroll = true;
              return;
            }
            dragging = true;
            ghost = showGhost(elementData, moveEv.clientX, moveEv.clientY);
            if (global.SFX) global.SFX.pickup();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('pickup');
          }
          moveEv.preventDefault();
          moveGhost(ghost, moveEv.clientX, moveEv.clientY);
          notifyParallax(moveEv.clientX, moveEv.clientY);
          clearDropHighlights();
          var targetIdx = findOuterSlotAt(moveEv.clientX, moveEv.clientY);
          if (targetIdx >= 0) {
            state.slotNodes[targetIdx].classList.add('drop-hot');
          }
        }

        function onUp(upEv) {
          global.removeEventListener('pointermove', onMove);
          global.removeEventListener('pointerup', onUp);
          global.removeEventListener('pointercancel', onUp);
          clearDropHighlights();
          dragLayerEl.innerHTML = '';

          if (cancelledByScroll) return;

          if (!dragging) {
            // Tap chip -> auto-insert into first empty slot
            var inserted = addToFirstEmptySlot(elementData.id);
            if (inserted >= 0) {
              if (global.SFX) global.SFX.pickup();
              if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
            } else if (options.onSlotsFull) {
              options.onSlotsFull();
            }
            return;
          }

          var targetIdx = findOuterSlotAt(upEv.clientX, upEv.clientY);
          if (targetIdx >= 0) {
            // Overwrite/replace existing element OR fill empty slot!
            setSlot(targetIdx, elementData.id);
            if (global.SFX) global.SFX.drop();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
            return;
          }

          // Dropped in general workbench area -> place in first empty slot
          if (isOverElement(workbenchEl, upEv.clientX, upEv.clientY, 0)) {
            var idx = addToFirstEmptySlot(elementData.id);
            if (idx >= 0) {
              if (global.SFX) global.SFX.drop();
            } else if (options.onSlotsFull) {
              options.onSlotsFull();
            }
          }
        }

        global.addEventListener('pointermove', onMove, { passive: false });
        global.addEventListener('pointerup', onUp);
        global.addEventListener('pointercancel', onUp);
      });
    }

    function attachOuterSlotPointer(node, slotIndex) {
      node.addEventListener('pointerdown', function (ev) {
        if (ev.button && ev.button !== 0) return;
        if (state.isMixing) return;
        var currentId = state.slots[slotIndex];
        if (!currentId) return;
        var elData = options.getElementById(currentId);
        if (!elData) return;

        var startX = ev.clientX;
        var startY = ev.clientY;
        var dragging = false;
        var ghost = null;

        function onMove(moveEv) {
          var dx = moveEv.clientX - startX;
          var dy = moveEv.clientY - startY;
          if (!dragging && Math.hypot(dx, dy) > 9) {
            dragging = true;
            node.style.opacity = '0.35';
            ghost = showGhost(elData, moveEv.clientX, moveEv.clientY);
            if (global.SFX) global.SFX.pickup();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('pickup');
          }
          if (!dragging) return;
          moveEv.preventDefault();
          moveGhost(ghost, moveEv.clientX, moveEv.clientY);
          notifyParallax(moveEv.clientX, moveEv.clientY);
          clearDropHighlights();

          if (isOverElement(trashEl, moveEv.clientX, moveEv.clientY, 14)) {
            if (trashEl) trashEl.classList.add('trash-hot');
          } else {
            var hoverIdx = findOuterSlotAt(moveEv.clientX, moveEv.clientY);
            if (hoverIdx >= 0 && hoverIdx !== slotIndex) {
              state.slotNodes[hoverIdx].classList.add('drop-hot');
            }
          }
        }

        function onUp(upEv) {
          global.removeEventListener('pointermove', onMove);
          global.removeEventListener('pointerup', onUp);
          global.removeEventListener('pointercancel', onUp);
          node.style.opacity = '1';
          clearDropHighlights();
          dragLayerEl.innerHTML = '';

          if (!dragging) {
            // Tap filled outer slot -> remove that element
            setSlot(slotIndex, null);
            if (global.SFX) global.SFX.drop();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
            return;
          }

          if (isOverElement(trashEl, upEv.clientX, upEv.clientY, 14)) {
            setSlot(slotIndex, null);
            if (global.SFX) global.SFX.drop();
            return;
          }

          var targetIdx = findOuterSlotAt(upEv.clientX, upEv.clientY);
          if (targetIdx >= 0 && targetIdx !== slotIndex) {
            var temp = state.slots[targetIdx];
            state.slots[targetIdx] = currentId;
            state.slots[slotIndex] = temp;
            state.centerResultId = null;
            state.centerResultMeta = null;
            renderAll();
            pulseSlot(targetIdx);
            scheduleAutoSave();
            if (global.SFX) global.SFX.drop();
            return;
          }

          // Dragged outside ring completely -> clear slot
          if (!isOverElement(stageEl, upEv.clientX, upEv.clientY, 18)) {
            setSlot(slotIndex, null);
            if (global.SFX) global.SFX.drop();
          }
        }

        global.addEventListener('pointermove', onMove, { passive: false });
        global.addEventListener('pointerup', onUp);
        global.addEventListener('pointercancel', onUp);
      });
    }

    function attachCenterPointer() {
      centerSlotEl.addEventListener('pointerdown', function (ev) {
        if (ev.button && ev.button !== 0) return;
        if (state.isMixing) return;
        var resId = state.centerResultId;
        var resData = resId ? options.getElementById(resId) : null;

        // If no result is sitting in center, simple tap triggers MIX
        if (!resData) {
          if (getFilledIds().length >= 2 && options.onTriggerMix) {
            options.onTriggerMix();
          }
          return;
        }

        // Result is in center -> allow dragging straight onto ANY outer slot to chain!
        var startX = ev.clientX;
        var startY = ev.clientY;
        var dragging = false;
        var ghost = null;

        function onMove(moveEv) {
          var dx = moveEv.clientX - startX;
          var dy = moveEv.clientY - startY;
          if (!dragging && Math.hypot(dx, dy) > 9) {
            dragging = true;
            ghost = showGhost(resData, moveEv.clientX, moveEv.clientY);
            if (global.SFX) global.SFX.pickup();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('pickup');
          }
          if (!dragging) return;
          moveEv.preventDefault();
          moveGhost(ghost, moveEv.clientX, moveEv.clientY);
          clearDropHighlights();
          var targetIdx = findOuterSlotAt(moveEv.clientX, moveEv.clientY);
          if (targetIdx >= 0) {
            state.slotNodes[targetIdx].classList.add('drop-hot');
          }
        }

        function onUp(upEv) {
          global.removeEventListener('pointermove', onMove);
          global.removeEventListener('pointerup', onUp);
          global.removeEventListener('pointercancel', onUp);
          clearDropHighlights();
          dragLayerEl.innerHTML = '';

          if (!dragging) {
            // Tap result -> place into first empty slot, or remind user to drag to replace
            var inserted = addToFirstEmptySlot(resData.id);
            if (inserted >= 0) {
              if (global.SFX) global.SFX.pickup();
              if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
            } else if (options.onSlotsFull) {
              options.onSlotsFull();
            }
            return;
          }

          var targetIdx = findOuterSlotAt(upEv.clientX, upEv.clientY);
          if (targetIdx >= 0) {
            setSlot(targetIdx, resData.id);
            if (global.SFX) global.SFX.drop();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
          }
        }

        global.addEventListener('pointermove', onMove, { passive: false });
        global.addEventListener('pointerup', onUp);
        global.addEventListener('pointercancel', onUp);
      });
    }

    function setMixing(active) {
      state.isMixing = Boolean(active);
      if (state.mixingTimer) {
        clearInterval(state.mixingTimer);
        state.mixingTimer = null;
      }
      if (state.isMixing) {
        state.mixingSeconds = 0;
        renderEnergyLinks();
        renderCenter();
        state.mixingTimer = setInterval(function () {
          state.mixingSeconds += 1;
          renderCenter();
        }, 1000);
      } else {
        renderEnergyLinks();
        renderCenter();
      }
    }

    function showResult(elementId, meta) {
      // IMPORTANT: keep all 6 outer slots untouched so player can overwrite/chain!
      state.centerResultId = elementId;
      state.centerResultMeta = meta || {};
      state.isMixing = false;
      if (state.mixingTimer) {
        clearInterval(state.mixingTimer);
        state.mixingTimer = null;
      }
      renderEnergyLinks();
      renderCenter();
      scheduleAutoSave();
    }

    function shakeCenter() {
      centerSlotEl.classList.remove('shake-reject');
      void centerSlotEl.offsetWidth;
      centerSlotEl.classList.add('shake-reject');
    }

    function autoTidy() {
      var packed = getFilledIds();
      state.slots = [null, null, null, null, null, null];
      for (var i = 0; i < packed.length && i < 6; i++) {
        state.slots[i] = packed[i];
      }
      renderAll();
      scheduleAutoSave();
    }

    function serializeWorkspace() {
      var items = [];
      for (var i = 0; i < 6; i++) {
        if (state.slots[i]) {
          items.push({
            instanceId: 'hex_slot_' + i,
            elementId: state.slots[i],
            x: Number((i / 5).toFixed(2)),
            y: 0.5,
            zIndex: i
          });
        }
      }
      if (state.centerResultId) {
        items.push({
          instanceId: 'hex_center',
          elementId: state.centerResultId,
          x: 0.5,
          y: 0.5,
          zIndex: 10
        });
      }
      return items;
    }

    function scheduleAutoSave() {
      if (state.saveTimer) clearTimeout(state.saveTimer);
      state.saveTimer = setTimeout(function () { saveNow(); }, 320);
    }

    function saveNow() {
      if (state.saveTimer) {
        clearTimeout(state.saveTimer);
        state.saveTimer = null;
      }
      if (options.onWorkspaceChanged) {
        options.onWorkspaceChanged(serializeWorkspace());
      }
    }

    function clearAll(skipSave) {
      var snapshot = serializeWorkspace();
      state.slots = [null, null, null, null, null, null];
      state.centerResultId = null;
      state.centerResultMeta = null;
      renderAll();
      if (!skipSave) saveNow();
      return snapshot;
    }

    function restoreWorkspace(itemsArray) {
      state.slots = [null, null, null, null, null, null];
      state.centerResultId = null;
      state.centerResultMeta = null;
      if (itemsArray && itemsArray.length) {
        var fallbackIdx = 0;
        for (var i = 0; i < itemsArray.length; i++) {
          var item = itemsArray[i];
          if (!item || !options.getElementById(item.elementId)) continue;
          if (item.instanceId && item.instanceId.indexOf('hex_slot_') === 0) {
            var idx = parseInt(item.instanceId.replace('hex_slot_', ''), 10);
            if (!isNaN(idx) && idx >= 0 && idx < 6) {
              state.slots[idx] = item.elementId;
            }
          } else if (item.instanceId === 'hex_center') {
            state.centerResultId = item.elementId;
          } else if (fallbackIdx < 6) {
            // Gracefully migrate legacy v1 free-canvas cards into outer slots
            state.slots[fallbackIdx] = item.elementId;
            fallbackIdx += 1;
          }
        }
      }
      renderAll();
    }

    initDom();

    return {
      buildChipElement: buildChipElement,
      attachDrawerChipDrag: attachDrawerChipDrag,
      addToFirstEmptySlot: addToFirstEmptySlot,
      getFilledIds: getFilledIds,
      getFilledSlotNormCoords: getFilledSlotNormCoords,
      getCenterNormCoord: getCenterNormCoord,
      setMixing: setMixing,
      showResult: showResult,
      shakeCenter: shakeCenter,
      autoTidy: autoTidy,
      clearAll: clearAll,
      restoreWorkspace: restoreWorkspace,
      layout: layout,
      saveNow: saveNow,
      getCardCount: function () { return getFilledIds().length + (state.centerResultId ? 1 : 0); },
      refresh: renderAll
    };
  }

  global.createHexForgeManager = createHexForgeManager;
})(window);
