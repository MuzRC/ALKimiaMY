(function (global) {
  'use strict';

  function createDragManager(options) {
    var workbenchEl = options.workbenchEl;
    var cardsLayerEl = options.cardsLayerEl;
    var dragLayerEl = options.dragLayerEl;
    var drawerEl = options.drawerEl;
    var trashEl = options.trashEl;

    var state = {
      cards: [], // { instanceId, elementId, x (0..1), y (0..1), zIndex, el, busy }
      zCounter: 10,
      instanceSeq: 1,
      activeDrag: null,
      lastTapId: null,
      lastTapTime: 0,
      saveTimer: null
    };

    function nextInstanceId() {
      state.instanceSeq += 1;
      return 'card_' + Date.now() + '_' + state.instanceSeq;
    }

    function getBounds() {
      return workbenchEl.getBoundingClientRect();
    }

    function clampNorm(val, minVal, maxVal) {
      return Math.max(minVal, Math.min(maxVal, val));
    }

    function applyCardPosition(card) {
      if (!card.el) return;
      card.el.style.left = (card.x * 100).toFixed(2) + '%';
      card.el.style.top = (card.y * 100).toFixed(2) + '%';
      card.el.style.zIndex = String(card.zIndex);
    }

    function buildChipElement(elementData, extraClass) {
      var el = document.createElement('div');
      var cat = elementData.category || 'misc';
      el.className = 'el-chip cat-' + cat + (extraClass ? ' ' + extraClass : '');
      var emojiSpan = document.createElement('span');
      emojiSpan.className = 'chip-emoji';
      emojiSpan.textContent = global.Icons ? global.Icons.safeEmoji(elementData.emoji, cat) : (elementData.emoji || '✨');

      var nameSpan = document.createElement('span');
      nameSpan.className = 'chip-name';
      nameSpan.textContent = elementData.name || elementData.id;

      el.appendChild(emojiSpan);
      el.appendChild(nameSpan);

      if (elementData.isFirstDiscovery) {
        var star = document.createElement('span');
        star.className = 'chip-star';
        star.textContent = '★';
        el.appendChild(star);
      }
      return el;
    }

    function scheduleAutoSave() {
      if (state.saveTimer) clearTimeout(state.saveTimer);
      state.saveTimer = setTimeout(function () {
        saveNow();
      }, 380);
    }

    function serializeWorkspace() {
      var out = [];
      for (var i = 0; i < state.cards.length; i++) {
        var c = state.cards[i];
        out.push({
          instanceId: c.instanceId,
          elementId: c.elementId,
          x: Number(c.x.toFixed(4)),
          y: Number(c.y.toFixed(4)),
          zIndex: c.zIndex
        });
      }
      return out;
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

    function findCardByInstance(instanceId) {
      for (var i = 0; i < state.cards.length; i++) {
        if (state.cards[i].instanceId === instanceId) return state.cards[i];
      }
      return null;
    }

    function removeCard(instanceId, skipSave) {
      for (var i = 0; i < state.cards.length; i++) {
        if (state.cards[i].instanceId === instanceId) {
          var c = state.cards[i];
          if (c.el && c.el.parentNode) c.el.parentNode.removeChild(c.el);
          state.cards.splice(i, 1);
          if (!skipSave) scheduleAutoSave();
          return c;
        }
      }
      return null;
    }

    function spawnCard(elementData, normX, normY, opts) {
      var o = opts || {};
      state.zCounter += 1;
      var card = {
        instanceId: o.instanceId || nextInstanceId(),
        elementId: elementData.id,
        x: clampNorm(normX, 0.08, 0.92),
        y: clampNorm(normY, 0.09, 0.84),
        zIndex: o.zIndex || state.zCounter,
        busy: false,
        el: null
      };
      if (card.zIndex > state.zCounter) state.zCounter = card.zIndex;

      var node = buildChipElement(elementData, 'workbench-card' + (o.animate ? ' pop-in' : ''));
      node.setAttribute('data-instance-id', card.instanceId);
      node.setAttribute('data-element-id', card.elementId);
      card.el = node;
      applyCardPosition(card);

      node.addEventListener('pointerdown', function (ev) {
        if (card.busy) return;
        if (ev.button && ev.button !== 0) return;
        ev.preventDefault();
        startWorkbenchCardDrag(ev, card);
      });

      cardsLayerEl.appendChild(node);
      state.cards.push(card);
      if (!o.skipSave) scheduleAutoSave();
      return card;
    }

    function findOverlappingCard(clientX, clientY, excludeInstanceId) {
      var bestCard = null;
      var bestDist = Infinity;
      for (var i = state.cards.length - 1; i >= 0; i--) {
        var c = state.cards[i];
        if (c.instanceId === excludeInstanceId || c.busy || !c.el) continue;
        var rect = c.el.getBoundingClientRect();
        var pad = 16;
        if (
          clientX >= rect.left - pad &&
          clientX <= rect.right + pad &&
          clientY >= rect.top - pad &&
          clientY <= rect.bottom + pad
        ) {
          var cx = rect.left + rect.width / 2;
          var cy = rect.top + rect.height / 2;
          var dist = Math.hypot(clientX - cx, clientY - cy);
          if (dist < bestDist) {
            bestDist = dist;
            bestCard = c;
          }
        }
      }
      return bestCard;
    }

    function isPointOverElement(el, clientX, clientY, pad) {
      if (!el) return false;
      var r = el.getBoundingClientRect();
      var p = pad || 0;
      return clientX >= r.left - p && clientX <= r.right + p && clientY >= r.top - p && clientY <= r.bottom + p;
    }

    function clearHoverVisuals() {
      for (var i = 0; i < state.cards.length; i++) {
        if (state.cards[i].el) state.cards[i].el.classList.remove('merge-target');
      }
      if (trashEl) trashEl.classList.remove('trash-hot');
    }

    function createGhost(elementData, clientX, clientY) {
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

    function notifySceneDrag(clientX, clientY) {
      if (global.Scene3D && typeof global.Scene3D.setPointer === 'function') {
        var b = getBounds();
        if (b.width > 0 && b.height > 0) {
          var nx = ((clientX - b.left) / b.width) * 2 - 1;
          var ny = -(((clientY - b.top) / b.height) * 2 - 1);
          global.Scene3D.setPointer(nx, ny);
        }
      }
    }

    function startWorkbenchCardDrag(ev, card) {
      var elementData = options.getElementById(card.elementId);
      if (!elementData) return;

      state.zCounter += 1;
      card.zIndex = state.zCounter;
      card.el.style.zIndex = String(card.zIndex);

      var startX = ev.clientX;
      var startY = ev.clientY;
      var moved = false;
      var ghost = null;
      var hoveredTarget = null;

      function onMove(moveEv) {
        var dx = moveEv.clientX - startX;
        var dy = moveEv.clientY - startY;
        if (!moved && Math.hypot(dx, dy) > 8) {
          moved = true;
          card.el.style.opacity = '0.22';
          ghost = createGhost(elementData, moveEv.clientX, moveEv.clientY);
          if (global.SFX) global.SFX.pickup();
          if (global.NativeBridge) global.NativeBridge.triggerHaptic('pickup');
        }
        if (!moved) return;

        moveEv.preventDefault();
        moveGhost(ghost, moveEv.clientX, moveEv.clientY);
        notifySceneDrag(moveEv.clientX, moveEv.clientY);

        clearHoverVisuals();
        var overTrash = isPointOverElement(trashEl, moveEv.clientX, moveEv.clientY, 14);
        if (overTrash) {
          if (trashEl) trashEl.classList.add('trash-hot');
          hoveredTarget = null;
        } else {
          hoveredTarget = findOverlappingCard(moveEv.clientX, moveEv.clientY, card.instanceId);
          if (hoveredTarget && hoveredTarget.el) {
            hoveredTarget.el.classList.add('merge-target');
          }
        }
      }

      function onUp(upEv) {
        global.removeEventListener('pointermove', onMove);
        global.removeEventListener('pointerup', onUp);
        global.removeEventListener('pointercancel', onUp);
        clearHoverVisuals();
        dragLayerEl.innerHTML = '';

        if (!moved) {
          // Detect double-tap to duplicate card
          var now = Date.now();
          if (state.lastTapId === card.instanceId && now - state.lastTapTime < 340) {
            state.lastTapId = null;
            state.lastTapTime = 0;
            spawnCard(elementData, card.x + 0.06, card.y + 0.05, { animate: true });
            if (global.SFX) global.SFX.pickup();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
          } else {
            state.lastTapId = card.instanceId;
            state.lastTapTime = now;
            if (global.SFX) global.SFX.tap();
          }
          return;
        }

        card.el.style.opacity = '1';
        var overTrash = isPointOverElement(trashEl, upEv.clientX, upEv.clientY, 14);
        var overDrawer = isPointOverElement(drawerEl, upEv.clientX, upEv.clientY, 0);

        if (overTrash || overDrawer) {
          removeCard(card.instanceId);
          if (global.SFX) global.SFX.drop();
          if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
          return;
        }

        var target = findOverlappingCard(upEv.clientX, upEv.clientY, card.instanceId);
        if (target && options.onAttemptCraft) {
          options.onAttemptCraft(card, target);
          return;
        }

        var b = getBounds();
        if (b.width > 0 && b.height > 0) {
          card.x = clampNorm((upEv.clientX - b.left) / b.width, 0.08, 0.92);
          card.y = clampNorm((upEv.clientY - b.top) / b.height, 0.09, 0.84);
          applyCardPosition(card);
          scheduleAutoSave();
          if (global.SFX) global.SFX.drop();
        }
      }

      global.addEventListener('pointermove', onMove, { passive: false });
      global.addEventListener('pointerup', onUp);
      global.addEventListener('pointercancel', onUp);
    }

    function attachDrawerChipDrag(chipNode, elementData) {
      chipNode.addEventListener('pointerdown', function (ev) {
        if (ev.button && ev.button !== 0) return;
        var startX = ev.clientX;
        var startY = ev.clientY;
        var dragging = false;
        var cancelledByScroll = false;
        var ghost = null;

        function onMove(moveEv) {
          if (cancelledByScroll) return;
          var dx = moveEv.clientX - startX;
          var dy = moveEv.clientY - startY;
          var dist = Math.hypot(dx, dy);

          if (!dragging) {
            if (dist < 10) return;
            // Allow normal vertical scroll inside drawer unless dragged upward/out toward canvas
            var b = getBounds();
            var inCanvas = moveEv.clientY < b.bottom + 8 && moveEv.clientX < b.right + 8;
            var mostlyVerticalDown = dy > 10 && Math.abs(dy) > Math.abs(dx) * 1.15;
            if (!inCanvas && mostlyVerticalDown) {
              cancelledByScroll = true;
              return;
            }
            dragging = true;
            ghost = createGhost(elementData, moveEv.clientX, moveEv.clientY);
            if (global.SFX) global.SFX.pickup();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('pickup');
          }

          moveEv.preventDefault();
          moveGhost(ghost, moveEv.clientX, moveEv.clientY);
          notifySceneDrag(moveEv.clientX, moveEv.clientY);

          clearHoverVisuals();
          var target = findOverlappingCard(moveEv.clientX, moveEv.clientY, null);
          if (target && target.el) target.el.classList.add('merge-target');
        }

        function onUp(upEv) {
          global.removeEventListener('pointermove', onMove);
          global.removeEventListener('pointerup', onUp);
          global.removeEventListener('pointercancel', onUp);
          clearHoverVisuals();
          dragLayerEl.innerHTML = '';

          if (cancelledByScroll) return;

          if (!dragging) {
            // Simple tap on drawer chip spawns it cleanly near center of workbench
            var rx = 0.28 + Math.random() * 0.44;
            var ry = 0.24 + Math.random() * 0.42;
            spawnCard(elementData, rx, ry, { animate: true });
            if (global.SFX) global.SFX.pickup();
            if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
            return;
          }

          var b = getBounds();
          var droppedInWorkbench =
            upEv.clientX >= b.left &&
            upEv.clientX <= b.right &&
            upEv.clientY >= b.top &&
            upEv.clientY <= b.bottom;

          if (!droppedInWorkbench) return;

          var nx = clampNorm((upEv.clientX - b.left) / b.width, 0.08, 0.92);
          var ny = clampNorm((upEv.clientY - b.top) / b.height, 0.09, 0.84);
          var target = findOverlappingCard(upEv.clientX, upEv.clientY, null);
          var freshCard = spawnCard(elementData, nx, ny, { animate: false, skipSave: Boolean(target) });

          if (target && options.onAttemptCraft) {
            options.onAttemptCraft(freshCard, target);
          } else {
            if (global.SFX) global.SFX.drop();
          }
        }

        global.addEventListener('pointermove', onMove, { passive: false });
        global.addEventListener('pointerup', onUp);
        global.addEventListener('pointercancel', onUp);
      });
    }

    function autoTidy() {
      if (state.cards.length === 0) return;
      var b = getBounds();
      var cols = Math.max(2, Math.min(5, Math.floor((b.width - 32) / 145)));
      var rows = Math.ceil(state.cards.length / cols);
      var xStep = 0.78 / Math.max(1, cols - 1);
      var yStep = Math.min(0.14, 0.62 / Math.max(1, rows - 1));

      for (var i = 0; i < state.cards.length; i++) {
        var col = i % cols;
        var row = Math.floor(i / cols);
        var card = state.cards[i];
        card.x = cols === 1 ? 0.5 : clampNorm(0.11 + col * xStep, 0.1, 0.9);
        card.y = rows === 1 ? 0.42 : clampNorm(0.16 + row * yStep, 0.12, 0.78);
        applyCardPosition(card);
      }
      scheduleAutoSave();
    }

    function clearAll(skipSave) {
      var snapshot = serializeWorkspace();
      cardsLayerEl.innerHTML = '';
      state.cards = [];
      if (!skipSave) saveNow();
      return snapshot;
    }

    function restoreWorkspace(itemsArray) {
      clearAll(true);
      if (!itemsArray || !itemsArray.length) return;
      for (var i = 0; i < itemsArray.length; i++) {
        var item = itemsArray[i];
        var elData = options.getElementById(item.elementId);
        if (!elData) continue;
        spawnCard(elData, Number(item.x) || 0.5, Number(item.y) || 0.45, {
          instanceId: item.instanceId,
          zIndex: item.zIndex,
          skipSave: true
        });
      }
    }

    function getCardCenterNormalized(card) {
      return { x: card.x, y: card.y };
    }

    return {
      buildChipElement: buildChipElement,
      spawnCard: spawnCard,
      removeCard: removeCard,
      findCardByInstance: findCardByInstance,
      attachDrawerChipDrag: attachDrawerChipDrag,
      autoTidy: autoTidy,
      clearAll: clearAll,
      restoreWorkspace: restoreWorkspace,
      saveNow: saveNow,
      getCardCount: function () { return state.cards.length; },
      getCardCenterNormalized: getCardCenterNormalized
    };
  }

  global.createDragManager = createDragManager;
})(window);
