(function (global) {
  'use strict';

  var appState = {
    elementsMap: new Map(),
    profile: null,
    medals: [],
    secretsData: { discoveredCount: 0, totalCount: 6, secrets: [] },
    settings: {
      theme: 'light',
      textSize: 'normal',
      graphicsQuality: 'smooth',
      soundEnabled: true,
      hapticsEnabled: true,
      engineMode: 'hybrid',
      aiActive: false,
      hasApiKey: false,
      maskedApiKey: '',
      modelName: 'gemini-2.5-flash',
      isOnline: false,
      onboardingDone: false
    },
    permissions: {
      canInstallPackages: false,
      notificationsGranted: true,
      ignoringBatteryOptimizations: false
    },
    appVersion: '1.1.0',
    updateInfo: null,
    sortMode: 'time',
    sortAsc: false,
    filterFirstOnly: false,
    searchQuery: '',
    medalFilter: 'all',
    collectionFilter: 'all',
    collectionSearch: '',
    activeProfileTab: 'profile',
    undoSnapshot: null,
    confirmCallback: null
  };

  var forge = null;
  var MODEL_PRESETS = ['gemini-2.5-flash-lite', 'gemini-2.5-flash', 'gemini-2.0-flash'];

  function syncModelSelector(modelName) {
    var selectEl = $('selectModelPreset');
    var customWrap = $('customModelWrap');
    var inputEl = $('inputModelName');
    if (!selectEl || !customWrap || !inputEl) return;
    var clean = String(modelName || 'gemini-2.5-flash').trim();
    if (MODEL_PRESETS.indexOf(clean) !== -1) {
      selectEl.value = clean;
      inputEl.value = clean;
      customWrap.classList.add('hidden');
    } else {
      selectEl.value = 'custom';
      inputEl.value = clean;
      customWrap.classList.remove('hidden');
    }
  }

  function getSelectedModelName() {
    var selectEl = $('selectModelPreset');
    var inputEl = $('inputModelName');
    if (selectEl && selectEl.value !== 'custom') {
      return selectEl.value;
    }
    return ((inputEl && inputEl.value) ? inputEl.value : 'gemini-2.5-flash').trim();
  }

  function $(id) {
    return document.getElementById(id);
  }

  function escapeHtml(str) {
    return String(str || '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;');
  }

  function formatNumber(n) {
    var num = Number(n) || 0;
    return num.toLocaleString('en-US');
  }

  function showToast(text, opts) {
    var o = opts || {};
    var stack = $('toastStack');
    if (!stack) return;

    while (stack.children.length >= 3) {
      stack.removeChild(stack.firstChild);
    }

    var item = document.createElement('div');
    item.className = 'toast-item' + (o.kind ? ' toast-' + o.kind : '');

    var label = document.createElement('span');
    label.className = 'toast-text';
    label.textContent = text;
    item.appendChild(label);

    if (o.actionLabel && typeof o.onAction === 'function') {
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'toast-action';
      btn.textContent = o.actionLabel;
      btn.addEventListener('click', function (ev) {
        ev.stopPropagation();
        dismiss();
        o.onAction();
      });
      item.appendChild(btn);
    }

    if (typeof o.onClick === 'function') {
      item.addEventListener('click', function () {
        dismiss();
        o.onClick();
      });
    }

    var dismissed = false;
    function dismiss() {
      if (dismissed) return;
      dismissed = true;
      if (item.parentNode) item.parentNode.removeChild(item);
    }

    stack.appendChild(item);
    setTimeout(dismiss, o.duration || 3200);
  }

  function openModal(modalId) {
    var el = $(modalId);
    if (el) el.classList.remove('hidden');
  }

  function closeModal(modalId) {
    var el = $(modalId);
    if (el) el.classList.add('hidden');
  }

  function closeAllModals() {
    var ids = ['confirmModal', 'profileModal', 'collectionModal', 'settingsModal'];
    for (var i = 0; i < ids.length; i++) closeModal(ids[i]);
  }

  function hasOpenModal() {
    var ids = ['confirmModal', 'profileModal', 'collectionModal', 'settingsModal'];
    for (var i = 0; i < ids.length; i++) {
      var el = $(ids[i]);
      if (el && !el.classList.contains('hidden')) return ids[i];
    }
    return null;
  }

  function askConfirm(title, message, okLabel, isDanger, onConfirm) {
    $('confirmTitle').textContent = title;
    $('confirmMessage').textContent = message;
    var okBtn = $('btnConfirmOk');
    okBtn.textContent = okLabel || 'Confirm';
    okBtn.className = isDanger ? 'danger-btn' : 'primary-btn';
    appState.confirmCallback = onConfirm;
    openModal('confirmModal');
  }

  function applySettingsToUi() {
    var s = appState.settings;
    document.body.classList.toggle('theme-dark', s.theme === 'dark');
    document.body.classList.toggle('theme-light', s.theme !== 'dark');
    document.body.classList.toggle('text-large', s.textSize === 'large');
    document.body.classList.toggle('text-normal', s.textSize !== 'large');

    if (global.SFX) global.SFX.setEnabled(Boolean(s.soundEnabled));

    var btnSound = $('btnSound');
    if (btnSound && global.Icons) {
      $('iconSound').innerHTML = s.soundEnabled ? global.Icons.ui.soundOn : global.Icons.ui.soundOff;
      btnSound.classList.toggle('muted', !s.soundEnabled);
    }

    var pill = $('btnEnginePill');
    var pillText = $('enginePillText');
    pill.classList.remove('online', 'offline', 'standby');
    if (s.engineMode === 'hybrid' && s.hasApiKey && s.isOnline) {
      pill.classList.add('online');
      pillText.textContent = 'AI Ready';
    } else if (s.engineMode === 'hybrid' && s.hasApiKey && !s.isOnline) {
      pill.classList.add('standby');
      pillText.textContent = 'No Net';
    } else if (s.engineMode === 'hybrid' && !s.hasApiKey) {
      pill.classList.add('standby');
      pillText.textContent = 'Add Key';
    } else {
      pill.classList.add('offline');
      pillText.textContent = 'Offline';
    }

    syncSegmented('segEngineMode', s.engineMode);
    syncSegmented('segTheme', s.theme);
    syncSegmented('segTextSize', s.textSize);
    syncSegmented('segGraphics', s.graphicsQuality);

    $('toggleSound').setAttribute('aria-checked', String(Boolean(s.soundEnabled)));
    $('toggleHaptics').setAttribute('aria-checked', String(Boolean(s.hapticsEnabled)));

    syncModelSelector(s.modelName || 'gemini-2.5-flash');
    $('apiKeyStatusNote').textContent = s.hasApiKey
      ? ('Saved key: ' + (s.maskedApiKey || '••••••••') + ' (leave blank to keep current key)')
      : 'No API key saved yet. Classic & secret offline recipes work anytime.';

    var ob = $('onboardingHint');
    if (ob) ob.classList.toggle('hidden', Boolean(s.onboardingDone));

    if (global.Scene3D && typeof global.Scene3D.applyConfig === 'function') {
      global.Scene3D.applyConfig({ theme: s.theme, quality: s.graphicsQuality });
    }
    if (forge) forge.layout();
  }

  function syncSegmented(containerId, activeValue) {
    var box = $(containerId);
    if (!box) return;
    var buttons = box.querySelectorAll('.seg-btn');
    for (var i = 0; i < buttons.length; i++) {
      buttons[i].classList.toggle('active', buttons[i].getAttribute('data-value') === activeValue);
    }
  }

  function renderTopBarProfile() {
    var p = appState.profile;
    var stats = (p && p.stats) ? p.stats : {};
    var offElFound = stats.offlineElementsFound !== undefined ? stats.offlineElementsFound : appState.elementsMap.size;
    var offElTotal = stats.offlineElementsTotal || 306;
    var offRecFound = stats.offlineRecipesFound || 0;
    var offRecTotal = stats.offlineRecipesTotal || 492;
    var aiFound = stats.discoveredAi || 0;

    var countText = formatNumber(offElFound) + '/' + formatNumber(offElTotal);
    if (aiFound > 0) countText += ' +' + formatNumber(aiFound) + ' AI';
    $('topFoundCount').textContent = countText;
    if (!p) return;

    $('topAvatarEmoji').textContent = p.avatarEmoji || '⚗️';
    $('btnProfile').className = 'avatar-btn frame-' + (p.frameId || 'clean');

    $('topRankSubtitle').textContent =
      (p.nickname || 'Alchemist') + ' · ' + formatNumber(offRecFound) + '/' + formatNumber(offRecTotal) + ' recipes';

    var pending = (p.stats && p.stats.pendingClaims) ? p.stats.pendingClaims : 0;
    $('topMedalDot').classList.toggle('hidden', pending <= 0);
    var tabBadge = $('tabMedalsDot');
    if (pending > 0) {
      tabBadge.textContent = String(pending);
      tabBadge.classList.remove('hidden');
    } else {
      tabBadge.classList.add('hidden');
    }

    var secBtn = $('colFilterSecretsBtn');
    if (secBtn) {
      var sd = (p.stats && p.stats.discoveredSecrets) ? p.stats.discoveredSecrets : 0;
      var st = (p.stats && p.stats.totalSecrets) ? p.stats.totalSecrets : 6;
      secBtn.textContent = 'Secrets (' + sd + '/' + st + ')';
    }
  }

  function renderDrawer() {
    var listEl = $('drawerList');
    if (!listEl) return;

    var query = (appState.searchQuery || '').trim().toLowerCase();
    var arr = [];
    appState.elementsMap.forEach(function (el) {
      if (appState.filterFirstOnly && !el.isFirstDiscovery && !el.isSecret) return;
      if (query && el.name.toLowerCase().indexOf(query) === -1) return;
      arr.push(el);
    });

    arr.sort(function (a, b) {
      var cmp = 0;
      if (appState.sortMode === 'name') {
        cmp = a.name.localeCompare(b.name);
      } else if (appState.sortMode === 'category') {
        cmp = (a.category || '').localeCompare(b.category || '') || a.name.localeCompare(b.name);
      } else {
        cmp = (a.discoveredAt || 0) - (b.discoveredAt || 0) || a.name.localeCompare(b.name);
      }
      return appState.sortAsc ? cmp : -cmp;
    });

    listEl.innerHTML = '';
    if (arr.length === 0) {
      var empty = document.createElement('div');
      empty.className = 'drawer-empty';
      empty.textContent = query || appState.filterFirstOnly
        ? 'No matching elements found.'
        : 'Start combining elements in the Hex Forge!';
      listEl.appendChild(empty);
      return;
    }

    var frag = document.createDocumentFragment();
    for (var i = 0; i < arr.length; i++) {
      var chip = forge.buildChipElement(arr[i], '');
      chip.setAttribute('role', 'listitem');
      forge.attachDrawerChipDrag(chip, arr[i]);
      frag.appendChild(chip);
    }
    listEl.appendChild(frag);
  }

  // ==================== HEX FORGE MIX EXECUTION ====================

  function handleTriggerMix() {
    var ids = forge.getFilledIds();
    if (ids.length < 2) {
      showToast('Place at least 2 elements in the Hex Forge.');
      return;
    }

    var slotCoords = forge.getFilledSlotNormCoords();
    var centerCoord = forge.getCenterNormCoord();

    forge.setMixing(true);
    if (global.Scene3D && typeof global.Scene3D.streamToCenter === 'function') {
      global.Scene3D.streamToCenter(slotCoords, centerCoord);
    }
    if (global.Scene3D && typeof global.Scene3D.pulseCrafting === 'function') {
      global.Scene3D.pulseCrafting(centerCoord.x, centerCoord.y);
    }

    global.NativeBridge.craftMany(ids).then(function (resp) {
      forge.setMixing(false);

      if (resp.settings) {
        appState.settings = resp.settings;
        applySettingsToUi();
      }
      if (resp.profile) appState.profile = resp.profile;
      if (resp.medals) appState.medals = resp.medals;
      if (resp.secrets) appState.secretsData = resp.secrets;

      if (resp.status === 'success' && resp.element) {
        var elData = resp.element;
        appState.elementsMap.set(elData.id, elData);
        renderDrawer();
        renderTopBarProfile();

        forge.showResult(elData.id, {
          source: resp.source,
          isNew: Boolean(resp.isNewDiscovery),
          isAiFirst: Boolean(resp.isAiFirstDiscovery),
          isSecret: Boolean(resp.isSecretDiscovery)
        });

        if (!appState.settings.onboardingDone) {
          appState.settings.onboardingDone = true;
          applySettingsToUi();
          global.NativeBridge.updateSetting('onboardingDone', 'true');
        }

        if (resp.isSecretDiscovery) {
          if (global.SFX && typeof global.SFX.secretDiscovery === 'function') {
            global.SFX.secretDiscovery();
          } else if (global.SFX) {
            global.SFX.medalClaim(5);
          }
          showToast('🔮 SECRET UNLOCKED: ' + elData.emoji + ' ' + elData.name + '!', {
            kind: 'secret',
            duration: 5000,
            actionLabel: 'Secrets',
            onAction: function () { openCollectionModal('secrets'); }
          });
        } else if (resp.isNewDiscovery) {
          if (global.SFX) global.SFX.discovery(Boolean(resp.isAiFirstDiscovery));
          var prefix = resp.isAiFirstDiscovery ? '★ AI First Discovery: ' : '✨ New Discovery: ';
          showToast(prefix + elData.emoji + ' ' + elData.name, { kind: 'discovery', duration: 3400 });
        } else {
          if (global.SFX) global.SFX.merge(elData.category);
        }

        if (global.Scene3D && typeof global.Scene3D.burstCraft === 'function') {
          global.Scene3D.burstCraft(
            centerCoord.x,
            centerCoord.y,
            elData.category,
            Boolean(resp.isNewDiscovery),
            Boolean(resp.isSecretDiscovery)
          );
        }

        notifyReadyMedals(resp.newlyReadyMedals);
        refreshVisibleModals();
        return;
      }

      forge.shakeCenter();
      if (global.SFX) global.SFX.error();
      renderTopBarProfile();
      notifyReadyMedals(resp.newlyReadyMedals);

      if (resp.status === 'timeout') {
        if (resp.autoSwitchedOffline) {
          showToast(resp.reason || 'AI timed out twice. Switched to Offline mode.', {
            kind: 'warn',
            duration: 4600,
            actionLabel: 'Settings',
            onAction: function () { openModal('settingsModal'); }
          });
        } else {
          showToast(resp.reason || 'AI request timed out. Try again.', {
            kind: 'warn',
            duration: 4200,
            actionLabel: 'Retry',
            onAction: function () { handleTriggerMix(); }
          });
        }
      } else if (resp.status === 'switched_offline') {
        showToast(resp.reason || 'AI server rejected request. Switched to Offline mode.', {
          kind: 'warn',
          duration: 4600,
          actionLabel: 'Settings',
          onAction: function () { openModal('settingsModal'); }
        });
      } else if (resp.status === 'no_recipe') {
        showToast(resp.reason || 'No recipe found for this combination.', { duration: 3000 });
      } else {
        showToast(resp.message || 'Could not combine elements.', { kind: 'warn' });
      }
    }).catch(function (err) {
      forge.setMixing(false);
      forge.shakeCenter();
      if (global.SFX) global.SFX.error();
      showToast((err && err.message) ? err.message : 'Crafting request failed.', {
        kind: 'warn',
        actionLabel: 'Retry',
        onAction: function () { handleTriggerMix(); }
      });
    });
  }

  function notifyReadyMedals(readyList) {
    if (!readyList || !readyList.length) return;
    var first = readyList[0];
    var msg = readyList.length > 1
      ? ('🏅 ' + readyList.length + ' Medals Ready to Claim!')
      : ('🏅 Medal Ready: ' + first.title + ' (' + first.tierName + ')');
    showToast(msg, {
      kind: 'medal',
      duration: 4500,
      actionLabel: 'Claim',
      onAction: function () { openProfilePanel('medals'); },
      onClick: function () { openProfilePanel('medals'); }
    });
  }

  // ==================== PROFILE & MEDALS PANEL ====================

  function openProfilePanel(initialTab) {
    switchProfileTab(initialTab || 'profile');
    renderProfileTab();
    renderMedalsTab();
    openModal('profileModal');
  }

  function switchProfileTab(tabName) {
    appState.activeProfileTab = tabName === 'medals' ? 'medals' : 'profile';
    var isMedals = appState.activeProfileTab === 'medals';
    $('tabBtnProfile').classList.toggle('active', !isMedals);
    $('tabBtnProfile').setAttribute('aria-selected', String(!isMedals));
    $('tabBtnMedals').classList.toggle('active', isMedals);
    $('tabBtnMedals').setAttribute('aria-selected', String(isMedals));
    $('tabPaneProfile').classList.toggle('hidden', isMedals);
    $('tabPaneMedals').classList.toggle('hidden', !isMedals);
  }

  function renderProfileTab() {
    var p = appState.profile;
    if (!p) return;
    var stats = p.stats || {};
    var rank = p.rank || {};

    $('profileAvatarRing').className = 'profile-avatar-ring frame-' + (p.frameId || 'clean');
    $('profileAvatarEmoji').textContent = p.avatarEmoji || '⚗️';
    $('profileNickname').textContent = p.nickname || 'Alchemist';
    $('profileLockTag').classList.toggle('hidden', !p.isNameLocked);
    $('profileNameEditRow').classList.toggle('hidden', Boolean(p.isNameLocked));
    if (!p.isNameLocked) {
      $('inputNickname').value = p.nickname === 'Alchemist' ? '' : (p.nickname || '');
    }

    $('profileRankTitle').textContent = rank.title || 'Novice';
    var discovered = stats.discoveredTotal || 0;
    if (rank.nextThreshold) {
      var prevT = rank.currentThreshold || 0;
      var span = Math.max(1, rank.nextThreshold - prevT);
      var pct = Math.max(0, Math.min(100, Math.round(((discovered - prevT) / span) * 100)));
      $('profileRankProgressText').textContent = formatNumber(discovered) + ' / ' + formatNumber(rank.nextThreshold);
      $('profileRankBar').style.width = pct + '%';
    } else {
      $('profileRankProgressText').textContent = formatNumber(discovered) + ' · MAX RANK';
      $('profileRankBar').style.width = '100%';
    }

    var showcase = $('profileShowcaseRack');
    showcase.innerHTML = '';
    var claimedList = appState.medals.filter(function (m) { return m.claimedTier > 0; });
    claimedList.sort(function (a, b) { return b.claimedTier - a.claimedTier || b.currentValue - a.currentValue; });
    var topFive = claimedList.slice(0, 5);
    if (topFive.length === 0) {
      var emptyNote = document.createElement('p');
      emptyNote.className = 'section-note';
      emptyNote.textContent = 'Claim medals in the Medals tab to display your highest honors here.';
      showcase.appendChild(emptyNote);
    } else {
      for (var s = 0; s < topFive.length; s++) {
        var m = topFive[s];
        var box = document.createElement('div');
        box.className = 'showcase-item';
        box.innerHTML =
          '<div class="showcase-svg">' + global.Icons.renderMedalSvg(m.claimedTier, m.icon, false) + '</div>' +
          '<div class="showcase-label">' + escapeHtml(m.title) + '</div>';
        showcase.appendChild(box);
      }
    }

    var mostUsedText = stats.mostUsedElement
      ? (stats.mostUsedElement.emoji + ' ' + stats.mostUsedElement.name)
      : '—';
    var statItems = [
      { value: formatNumber(discovered), label: 'Total Found' },
      { value: formatNumber(stats.discoveredBase || 0) + '/' + formatNumber(stats.totalBase || 0) + ' (' + (stats.basePercent || 0) + '%)', label: 'Classic Offline' },
      { value: (stats.discoveredSecrets || 0) + ' / ' + (stats.totalSecrets || 6), label: 'Secret Recipes' },
      { value: formatNumber(stats.multiMixCrafts || 0), label: 'Hex Combos (3–6)' },
      { value: formatNumber(stats.discoveredAi || 0), label: 'AI Forged' },
      { value: formatNumber(stats.totalClaimedTiers || 0) + ' / ' + formatNumber(stats.maxPossibleTiers || 100), label: 'Medal Tiers' },
      { value: formatNumber(stats.totalCrafts || 0) + ' (' + (stats.successRate || 0) + '%)', label: 'Crafts & Rate' },
      { value: 'Tier ' + (stats.maxTier || 0) + ' · ' + (stats.dailyStreak || 0) + 'd', label: 'Max Tier & Streak' },
      { value: mostUsedText, label: 'Most Used' }
    ];
    var statsGrid = $('profileStatsGrid');
    statsGrid.innerHTML = '';
    for (var k = 0; k < statItems.length; k++) {
      var tile = document.createElement('div');
      tile.className = 'stat-tile';
      tile.innerHTML =
        '<div class="stat-value">' + escapeHtml(statItems[k].value) + '</div>' +
        '<div class="stat-label">' + escapeHtml(statItems[k].label) + '</div>';
      statsGrid.appendChild(tile);
    }

    var avGrid = $('avatarPickerGrid');
    avGrid.innerHTML = '';
    var avatars = p.avatars || [];
    for (var a = 0; a < avatars.length; a++) {
      (function (opt) {
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'avatar-choice' + (opt.id === p.avatarId ? ' selected' : '');
        btn.title = opt.label;
        btn.textContent = opt.emoji;
        btn.addEventListener('click', function () {
          if (global.SFX) global.SFX.tap();
          global.NativeBridge.setAvatar(opt.id).then(function (res) {
            if (res.profile) appState.profile = res.profile;
            renderTopBarProfile();
            renderProfileTab();
          });
        });
        avGrid.appendChild(btn);
      })(avatars[a]);
    }

    var frGrid = $('framePickerGrid');
    frGrid.innerHTML = '';
    var frames = p.frames || [];
    for (var f = 0; f < frames.length; f++) {
      (function (fr) {
        var btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'frame-choice' + (fr.id === p.frameId ? ' selected' : '') + (fr.unlocked ? '' : ' locked');
        btn.innerHTML =
          '<span class="frame-preview frame-' + escapeHtml(fr.id) + '"></span>' +
          '<span><div class="frame-choice-title">' + escapeHtml(fr.title) + '</div>' +
          '<div class="frame-choice-req">' + (fr.unlocked ? 'Unlocked' : ('Claim ' + fr.requiredClaimedTiers + ' tiers')) + '</div></span>';
        btn.addEventListener('click', function () {
          if (!fr.unlocked) {
            showToast('Claim ' + fr.requiredClaimedTiers + ' medal tiers to unlock ' + fr.title + '.');
            return;
          }
          if (global.SFX) global.SFX.tap();
          global.NativeBridge.setFrame(fr.id).then(function (res) {
            if (res.profile) appState.profile = res.profile;
            renderTopBarProfile();
            renderProfileTab();
          });
        });
        frGrid.appendChild(btn);
      })(frames[f]);
    }
  }

  function renderMedalsTab(promotingId) {
    var p = appState.profile;
    var stats = (p && p.stats) ? p.stats : {};
    var pending = stats.pendingClaims || 0;
    var totalClaimed = stats.totalClaimedTiers || 0;
    var maxTiers = stats.maxPossibleTiers || 100;

    $('medalsSummaryText').textContent = totalClaimed + ' / ' + maxTiers + ' tiers claimed';
    var claimAllBtn = $('btnClaimAll');
    if (pending > 0) {
      claimAllBtn.textContent = 'Claim All (' + pending + ')';
      claimAllBtn.classList.remove('hidden');
    } else {
      claimAllBtn.classList.add('hidden');
    }

    var grid = $('medalsGrid');
    grid.innerHTML = '';
    var list = appState.medals.filter(function (m) {
      if (appState.medalFilter === 'all') return true;
      if (appState.medalFilter === 'ready') return Boolean(m.canClaim);
      return m.group === appState.medalFilter;
    });

    list.sort(function (a, b) {
      if (a.canClaim !== b.canClaim) return a.canClaim ? -1 : 1;
      if (a.id === 'secret_grimoire') return -1;
      if (b.id === 'secret_grimoire') return 1;
      return b.claimedTier - a.claimedTier;
    });

    if (list.length === 0) {
      var empty = document.createElement('div');
      empty.className = 'drawer-empty';
      empty.textContent = appState.medalFilter === 'ready'
        ? 'No medals ready to claim right now. Keep crafting!'
        : 'No medals in this category.';
      grid.appendChild(empty);
      return;
    }

    for (var i = 0; i < list.length; i++) {
      (function (m) {
        var card = document.createElement('div');
        card.className = 'medal-card' + (m.canClaim ? ' ready' : '') + (promotingId === m.id ? ' promoting' : '');

        var dotsHtml = '<div class="medal-dots">';
        for (var t = 1; t <= 5; t++) {
          dotsHtml += '<span class="medal-dot' + (t <= m.claimedTier ? (' t' + t) : '') + '"></span>';
        }
        dotsHtml += '</div>';

        var target = m.nextTarget || 1;
        var pct = m.isMaxed ? 100 : Math.max(0, Math.min(100, Math.round((m.currentValue / target) * 100)));
        var suffix = m.unitSuffix || '';
        var progressLabel = m.isMaxed
          ? (formatNumber(m.currentValue) + suffix + ' · MAX')
          : (formatNumber(m.currentValue) + suffix + ' / ' + formatNumber(target) + suffix);

        var actionHtml = '';
        if (m.canClaim) {
          actionHtml = '<button class="medal-claim-btn" type="button">Claim ' + escapeHtml(m.nextTierName) + '</button>';
        } else if (m.isMaxed) {
          actionHtml = '<div class="medal-max-tag">★ MYTHIC MAXED</div>';
        }

        card.innerHTML =
          '<div>' +
          '<div class="medal-art">' + global.Icons.renderMedalSvg(m.claimedTier, m.icon, m.canClaim) + '</div>' +
          dotsHtml +
          '<div class="medal-title">' + escapeHtml(m.title) + '</div>' +
          '<div class="medal-desc">' + escapeHtml(m.description) + '</div>' +
          '</div>' +
          '<div>' +
          '<div class="medal-tier-row"><span>' + escapeHtml(m.claimedTierName) + '</span><span>' + escapeHtml(progressLabel) + '</span></div>' +
          '<div class="progress-track"><div class="progress-fill" style="width:' + pct + '%;"></div></div>' +
          actionHtml +
          '</div>';

        var claimBtn = card.querySelector('.medal-claim-btn');
        if (claimBtn) {
          claimBtn.addEventListener('click', function () {
            global.NativeBridge.claimMedal(m.id).then(function (res) {
              if (!res.claimed) return;
              if (res.profile) appState.profile = res.profile;
              if (res.medals) appState.medals = res.medals;
              if (global.SFX) global.SFX.medalClaim(res.newClaimedTier);
              if (global.Scene3D && typeof global.Scene3D.burstMedal === 'function') {
                global.Scene3D.burstMedal(res.newClaimedTier);
              }
              renderTopBarProfile();
              renderProfileTab();
              renderMedalsTab(m.id);
              showToast('🏅 ' + m.title + ' promoted to ' + res.tierName + '!', { kind: 'medal' });
            });
          });
        }
        grid.appendChild(card);
      })(list[i]);
    }
  }

  // ==================== COLLECTION & SECRET GRIMOIRE ====================

  function openCollectionModal(initialFilter) {
    if (initialFilter) {
      appState.collectionFilter = initialFilter;
      var cPills = $('collectionFilters').querySelectorAll('.filter-pill');
      for (var i = 0; i < cPills.length; i++) {
        cPills[i].classList.toggle('active', cPills[i].getAttribute('data-col-filter') === initialFilter);
      }
    }
    $('collectionDetailBox').classList.add('hidden');
    if (appState.collectionFilter === 'secrets') {
      global.NativeBridge.getSecretGrimoire().then(function (sec) {
        appState.secretsData = sec;
        renderCollectionModal();
      }).catch(function () { renderCollectionModal(); });
    } else {
      renderCollectionModal();
    }
    openModal('collectionModal');
  }

  function renderCollectionModal() {
    var stats = (appState.profile && appState.profile.stats) ? appState.profile.stats : {};
    var offElFound = stats.offlineElementsFound !== undefined ? stats.offlineElementsFound : appState.elementsMap.size;
    var offElTotal = stats.offlineElementsTotal || 306;
    var offRecFound = stats.offlineRecipesFound || 0;
    var offRecTotal = stats.offlineRecipesTotal || 492;
    $('collectionSummaryBar').textContent =
      'Elements: ' + formatNumber(offElFound) + '/' + formatNumber(offElTotal) +
      ' · Recipes: ' + formatNumber(offRecFound) + '/' + formatNumber(offRecTotal) +
      ' · Secrets: ' + (stats.discoveredSecrets || 0) + '/' + (stats.totalSecrets || 6) +
      ' · AI: ' + formatNumber(stats.discoveredAi || 0);

    var isSecrets = appState.collectionFilter === 'secrets';
    $('collectionSearchWrap').classList.toggle('hidden', isSecrets);
    $('collectionGrid').classList.toggle('hidden', isSecrets);
    $('secretGrimoireGrid').classList.toggle('hidden', !isSecrets);

    if (isSecrets) {
      $('collectionDetailBox').classList.add('hidden');
      renderSecretGrimoire();
      return;
    }

    var q = (appState.collectionSearch || '').trim().toLowerCase();
    var arr = [];
    appState.elementsMap.forEach(function (el) {
      if (appState.collectionFilter === 'base' && el.source === 'ai') return;
      if (appState.collectionFilter === 'ai' && el.source !== 'ai') return;
      if (appState.collectionFilter === 'first' && !el.isFirstDiscovery) return;
      if (q && el.name.toLowerCase().indexOf(q) === -1) return;
      arr.push(el);
    });
    arr.sort(function (a, b) { return (b.discoveredAt || 0) - (a.discoveredAt || 0); });

    var grid = $('collectionGrid');
    grid.innerHTML = '';
    if (arr.length === 0) {
      grid.innerHTML = '<div class="drawer-empty">No elements match this filter.</div>';
      return;
    }

    var frag = document.createDocumentFragment();
    for (var i = 0; i < arr.length; i++) {
      (function (elData) {
        var chip = forge.buildChipElement(elData, '');
        chip.addEventListener('click', function () {
          if (global.SFX) global.SFX.tap();
          showCollectionDetail(elData.id);
        });
        frag.appendChild(chip);
      })(arr[i]);
    }
    grid.appendChild(frag);
  }

  function renderSecretGrimoire() {
    var box = $('secretGrimoireGrid');
    box.innerHTML = '';
    var list = (appState.secretsData && appState.secretsData.secrets) ? appState.secretsData.secrets : [];
    if (!list.length) {
      box.innerHTML = '<div class="drawer-empty">Secret Grimoire is still loading...</div>';
      return;
    }
    for (var i = 0; i < list.length; i++) {
      (function (sec) {
        var card = document.createElement('div');
        card.className = 'secret-card' + (sec.discovered ? ' unlocked' : '');

        var formulaHtml = '';
        if (sec.discovered && sec.ingredients && sec.ingredients.length) {
          var parts = [];
          for (var j = 0; j < sec.ingredients.length; j++) {
            parts.push(sec.ingredients[j].emoji + ' ' + sec.ingredients[j].name);
          }
          formulaHtml = '<div class="secret-formula">' + escapeHtml(parts.join(' + ')) + ' = ' +
            escapeHtml(sec.emoji + ' ' + sec.name) + '</div>' +
            '<button class="primary-btn compact-btn" type="button">Place in Slot</button>';
        }

        card.innerHTML =
          '<div class="secret-card-head">' +
          '<div class="secret-card-title">' + escapeHtml((sec.emoji || '❓') + ' ' + (sec.name || '???')) + '</div>' +
          '<span class="secret-count-badge">' + sec.ingredientCount + ' Elements</span>' +
          '</div>' +
          '<p class="secret-clue">' + escapeHtml(sec.clue || '') + '</p>' +
          formulaHtml;

        var placeBtn = card.querySelector('button');
        if (placeBtn && sec.discovered) {
          placeBtn.addEventListener('click', function () {
            var idx = forge.addToFirstEmptySlot(sec.id);
            if (idx >= 0) {
              if (global.SFX) global.SFX.pickup();
              closeModal('collectionModal');
            } else {
              showToast('All 6 slots filled — drag onto a slot to replace it.');
            }
          });
        }
        box.appendChild(card);
      })(list[i]);
    }
  }

  function showCollectionDetail(elementId) {
    var box = $('collectionDetailBox');
    box.classList.remove('hidden');
    box.innerHTML = '<div class="detail-meta">Loading recipes...</div>';

    global.NativeBridge.getElementRecipes(elementId).then(function (res) {
      if (!res.found || !res.element) {
        box.classList.add('hidden');
        return;
      }
      var el = res.element;
      var recipes = res.recipes || [];
      var recipesHtml = '';
      if (el.source === 'starter') {
        recipesHtml = '<div class="recipe-line">Starter Base Element</div>';
      } else if (recipes.length === 0) {
        recipesHtml = '<div class="recipe-line">No player-discovered recipe recorded yet.</div>';
      } else {
        for (var i = 0; i < recipes.length; i++) {
          var r = recipes[i];
          var lhs = '';
          if (r.ingredients && r.ingredients.length >= 2) {
            var parts = [];
            for (var j = 0; j < r.ingredients.length; j++) {
              parts.push(r.ingredients[j].emoji + ' ' + r.ingredients[j].name);
            }
            lhs = parts.join(' + ');
          } else {
            lhs = r.aEmoji + ' ' + r.aName + ' + ' + r.bEmoji + ' ' + r.bName;
          }
          recipesHtml += '<div class="recipe-line">' +
            (r.isSecret ? '🔮 ' : '') +
            escapeHtml(lhs) + ' = ' +
            escapeHtml(el.emoji + ' ' + el.name) + '</div>';
        }
      }

      box.innerHTML =
        '<div class="detail-header">' +
        '<div class="detail-title">' + escapeHtml(el.emoji + ' ' + el.name) + '</div>' +
        '<button id="btnSpawnFromCollection" class="primary-btn compact-btn" type="button">Place in Slot</button>' +
        '</div>' +
        '<div class="detail-meta">Category: ' + escapeHtml(el.category) + ' · Tier ' + (el.tier || 0) + ' · Source: ' + escapeHtml(el.isSecret ? 'secret' : el.source) + '</div>' +
        recipesHtml;

      var spawnBtn = $('btnSpawnFromCollection');
      if (spawnBtn) {
        spawnBtn.addEventListener('click', function () {
          var idx = forge.addToFirstEmptySlot(el.id);
          if (idx >= 0) {
            if (global.SFX) global.SFX.pickup();
            closeModal('collectionModal');
          } else {
            showToast('All 6 slots filled — drag onto a slot to replace it.');
          }
        });
      }
    });
  }

  function renderPermissions() {
    var perms = appState.permissions || {};
    setPermBtn('btnPermInstall', perms.canInstallPackages);
    setPermBtn('btnPermNotif', perms.notificationsGranted);
    setPermBtn('btnPermBattery', perms.ignoringBatteryOptimizations);
  }

  function setPermBtn(id, granted) {
    var btn = $(id);
    if (!btn) return;
    btn.classList.toggle('granted', Boolean(granted));
    btn.textContent = granted ? 'Granted' : 'Allow';
  }

  function applyUpdateProgress(payload) {
    if (!payload) return;
    var wrap = $('updateProgressWrap');
    var bar = $('updateProgressBar');
    var label = $('updateProgressLabel');
    var statusText = $('updateStatusText');
    var btnDownload = $('btnDownloadUpdate');
    var btnInstall = $('btnInstallUpdate');
    var btnBrowser = $('btnOpenUpdateBrowser');

    var st = payload.state || 'idle';
    if (st === 'downloading') {
      var pct = Math.max(0, Math.min(100, Number(payload.progress) || 0));
      wrap.classList.remove('hidden');
      label.classList.remove('hidden');
      bar.style.width = pct + '%';
      label.textContent = pct + '% downloaded (background active)';
      statusText.textContent = payload.message || 'Downloading ALKimiaMY update...';
      btnDownload.classList.add('hidden');
      btnInstall.classList.add('hidden');
    } else if (st === 'ready') {
      wrap.classList.remove('hidden');
      label.classList.remove('hidden');
      bar.style.width = '100%';
      label.textContent = '100% — Ready to install';
      statusText.textContent = payload.message || 'Update downloaded! Tap Install APK.';
      btnDownload.classList.add('hidden');
      btnInstall.classList.remove('hidden');
      if (appState.updateInfo && appState.updateInfo.downloadUrl) {
        btnBrowser.classList.remove('hidden');
      }
    } else if (st === 'error') {
      wrap.classList.add('hidden');
      label.classList.add('hidden');
      statusText.textContent = payload.message || 'Download failed. Try Open in Browser.';
      if (appState.updateInfo && appState.updateInfo.downloadUrl) {
        btnDownload.classList.remove('hidden');
        btnBrowser.classList.remove('hidden');
      }
    }
  }

  function refreshVisibleModals() {
    if (!$('profileModal').classList.contains('hidden')) {
      renderProfileTab();
      renderMedalsTab();
    }
    if (!$('collectionModal').classList.contains('hidden')) {
      renderCollectionModal();
    }
  }

  function bindUiEvents() {
    if (global.Icons) {
      $('iconMenu').innerHTML = global.Icons.ui.menu;
      $('iconCollection').innerHTML = global.Icons.ui.collection;
      $('iconHint').innerHTML = global.Icons.ui.hint;
      $('iconTidy').innerHTML = global.Icons.ui.tidy;
      $('iconSweep').innerHTML = global.Icons.ui.sweep;
      $('iconSound').innerHTML = global.Icons.ui.soundOn;
      $('iconTrash').innerHTML = global.Icons.ui.trash;
    }

    $('btnProfile').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      openProfilePanel('profile');
    });

    $('btnEnginePill').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      var s = appState.settings;
      if (!s.hasApiKey && s.engineMode === 'hybrid') {
        openModal('settingsModal');
        showToast('Paste your Gemini API key in Settings to enable Hybrid AI.');
        return;
      }
      var nextMode = s.engineMode === 'hybrid' ? 'offline' : 'hybrid';
      global.NativeBridge.updateSetting('engineMode', nextMode).then(function (res) {
        if (res.settings) appState.settings = res.settings;
        applySettingsToUi();
        showToast(nextMode === 'hybrid' ? 'Hybrid AI mode enabled.' : 'Switched to Offline mode.');
      });
    });

    $('btnMenu').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      global.NativeBridge.getPermissionStatus().then(function (p) {
        appState.permissions = p;
        renderPermissions();
      }).catch(function () {});
      openModal('settingsModal');
    });

    $('btnCollection').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      openCollectionModal();
    });

    $('btnHint').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      global.NativeBridge.getHint().then(function (res) {
        $('hintBannerText').textContent = res.message || 'Fill 2 to 6 slots and tap MIX!';
        $('hintBanner').classList.remove('hidden');
      });
    });

    $('btnCloseHint').addEventListener('click', function () {
      $('hintBanner').classList.add('hidden');
    });

    $('btnAutoTidy').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      if (global.NativeBridge) global.NativeBridge.triggerHaptic('tap');
      forge.autoTidy();
    });

    $('btnSweep').addEventListener('click', function () {
      if (forge.getCardCount() === 0) {
        showToast('Hex Forge is already empty.');
        return;
      }
      var snap = forge.clearAll(false);
      appState.undoSnapshot = snap;
      if (global.SFX) global.SFX.sweep();
      global.NativeBridge.recordSweep().then(function (res) {
        if (res.profile) appState.profile = res.profile;
        if (res.medals) appState.medals = res.medals;
        renderTopBarProfile();
        notifyReadyMedals(res.newlyReadyMedals);
      }).catch(function () {});

      showToast('Hex Forge cleared.', {
        duration: 3400,
        actionLabel: 'Undo',
        onAction: function () {
          if (appState.undoSnapshot) {
            forge.restoreWorkspace(appState.undoSnapshot);
            forge.saveNow();
            appState.undoSnapshot = null;
            if (global.SFX) global.SFX.pickup();
          }
        }
      });
    });

    $('btnSound').addEventListener('click', function () {
      var nextVal = !appState.settings.soundEnabled;
      appState.settings.soundEnabled = nextVal;
      applySettingsToUi();
      if (nextVal && global.SFX) global.SFX.tap();
      global.NativeBridge.updateSetting('soundEnabled', String(nextVal));
    });

    $('btnFilterFirst').addEventListener('click', function () {
      appState.filterFirstOnly = !appState.filterFirstOnly;
      $('btnFilterFirst').classList.toggle('active', appState.filterFirstOnly);
      if (global.SFX) global.SFX.tap();
      renderDrawer();
    });

    $('btnSortCycle').addEventListener('click', function () {
      var order = ['time', 'name', 'category'];
      var labels = { time: 'Time', name: 'Name', category: 'Cat' };
      var nextIdx = (order.indexOf(appState.sortMode) + 1) % order.length;
      appState.sortMode = order[nextIdx];
      $('sortModeLabel').textContent = labels[appState.sortMode];
      if (global.SFX) global.SFX.tap();
      renderDrawer();
    });

    $('btnSortDir').addEventListener('click', function () {
      appState.sortAsc = !appState.sortAsc;
      $('btnSortDir').textContent = appState.sortAsc ? '↑' : '↓';
      if (global.SFX) global.SFX.tap();
      renderDrawer();
    });

    $('drawerSearch').addEventListener('input', function (ev) {
      appState.searchQuery = ev.target.value || '';
      $('btnClearSearch').classList.toggle('hidden', appState.searchQuery.length === 0);
      renderDrawer();
    });

    $('btnClearSearch').addEventListener('click', function () {
      appState.searchQuery = '';
      $('drawerSearch').value = '';
      $('btnClearSearch').classList.add('hidden');
      renderDrawer();
    });

    bindDrawerResize();

    var closers = document.querySelectorAll('[data-close-modal]');
    for (var i = 0; i < closers.length; i++) {
      closers[i].addEventListener('click', function (ev) {
        if (global.SFX) global.SFX.tap();
        closeModal(ev.currentTarget.getAttribute('data-close-modal'));
      });
    }

    var backdrops = document.querySelectorAll('.modal-backdrop');
    for (var b = 0; b < backdrops.length; b++) {
      backdrops[b].addEventListener('click', function (ev) {
        if (ev.target === ev.currentTarget) closeModal(ev.currentTarget.id);
      });
    }

    $('btnConfirmCancel').addEventListener('click', function () {
      appState.confirmCallback = null;
      closeModal('confirmModal');
    });
    $('btnConfirmOk').addEventListener('click', function () {
      var cb = appState.confirmCallback;
      appState.confirmCallback = null;
      closeModal('confirmModal');
      if (typeof cb === 'function') cb();
    });

    $('tabBtnProfile').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      switchProfileTab('profile');
      renderProfileTab();
    });
    $('tabBtnMedals').addEventListener('click', function () {
      if (global.SFX) global.SFX.tap();
      switchProfileTab('medals');
      renderMedalsTab();
    });

    $('btnSaveNickname').addEventListener('click', function () {
      var candidate = ($('inputNickname').value || '').trim();
      if (candidate.length < 3 || candidate.length > 18) {
        showToast('Use 3 to 18 letters, numbers, spaces, dots, or underscores.', { kind: 'warn' });
        return;
      }
      askConfirm(
        'Lock Nickname Forever?',
        'You can only set your nickname once ("' + candidate + '"). Confirm this name?',
        'Yes, Lock Name',
        false,
        function () {
          global.NativeBridge.lockNickname(candidate).then(function (res) {
            if (res.ok) {
              if (res.profile) appState.profile = res.profile;
              if (global.SFX) global.SFX.discovery(false);
              renderTopBarProfile();
              renderProfileTab();
              showToast('Nickname locked as ' + res.nickname + '!', { kind: 'discovery' });
            } else {
              showToast(res.message || 'Invalid nickname.', { kind: 'warn' });
            }
          });
        }
      );
    });

    $('btnShareLabCard').addEventListener('click', function () {
      var p = appState.profile || {};
      var stats = p.stats || {};
      var rank = p.rank || {};
      var text =
        '⚗️ ALKimiaMY Lab Card\n' +
        (p.avatarEmoji || '⚗️') + ' ' + (p.nickname || 'Alchemist') + ' — ' + (rank.title || 'Novice') + '\n' +
        '✨ Discovered: ' + (stats.discoveredTotal || 0) + ' (Classic ' + (stats.basePercent || 0) + '% · Secrets ' + (stats.discoveredSecrets || 0) + '/' + (stats.totalSecrets || 6) + ' · AI ' + (stats.discoveredAi || 0) + ')\n' +
        '🏅 Medals Claimed: ' + (stats.totalClaimedTiers || 0) + '/' + (stats.maxPossibleTiers || 100) + '\n' +
        '🔥 Max Tier: ' + (stats.maxTier || 0) + ' · Daily Streak: ' + (stats.dailyStreak || 0) + 'd';
      global.NativeBridge.shareLabCard(text);
    });

    var mPills = $('medalFilters').querySelectorAll('.filter-pill');
    for (var m = 0; m < mPills.length; m++) {
      mPills[m].addEventListener('click', function (ev) {
        appState.medalFilter = ev.currentTarget.getAttribute('data-medal-filter');
        for (var j = 0; j < mPills.length; j++) {
          mPills[j].classList.toggle('active', mPills[j] === ev.currentTarget);
        }
        renderMedalsTab();
      });
    }

    $('btnClaimAll').addEventListener('click', function () {
      global.NativeBridge.claimAllMedals().then(function (res) {
        if (!res.claimed) return;
        if (res.profile) appState.profile = res.profile;
        if (res.medals) appState.medals = res.medals;
        if (global.SFX) global.SFX.medalClaim(res.highestTierClaimed || 3);
        if (global.Scene3D && typeof global.Scene3D.burstMedal === 'function') {
          global.Scene3D.burstMedal(res.highestTierClaimed || 3);
        }
        renderTopBarProfile();
        renderProfileTab();
        renderMedalsTab();
        showToast('🏅 Claimed ' + res.claimedCount + ' medal tier(s)!', { kind: 'medal' });
      });
    });

    $('collectionSearch').addEventListener('input', function (ev) {
      appState.collectionSearch = ev.target.value || '';
      renderCollectionModal();
    });
    var cPills = $('collectionFilters').querySelectorAll('.filter-pill');
    for (var c = 0; c < cPills.length; c++) {
      cPills[c].addEventListener('click', function (ev) {
        appState.collectionFilter = ev.currentTarget.getAttribute('data-col-filter');
        for (var j = 0; j < cPills.length; j++) {
          cPills[j].classList.toggle('active', cPills[j] === ev.currentTarget);
        }
        if (appState.collectionFilter === 'secrets') {
          global.NativeBridge.getSecretGrimoire().then(function (sec) {
            appState.secretsData = sec;
            renderCollectionModal();
          }).catch(function () { renderCollectionModal(); });
        } else {
          renderCollectionModal();
        }
      });
    }

    bindSegmentedControl('segEngineMode', 'engineMode');
    bindSegmentedControl('segTheme', 'theme');
    bindSegmentedControl('segTextSize', 'textSize');
    bindSegmentedControl('segGraphics', 'graphicsQuality');

    $('toggleSound').addEventListener('click', function () {
      var nextVal = !appState.settings.soundEnabled;
      global.NativeBridge.updateSetting('soundEnabled', String(nextVal)).then(function (res) {
        if (res.settings) appState.settings = res.settings;
        applySettingsToUi();
        if (nextVal && global.SFX) global.SFX.tap();
      });
    });

    $('toggleHaptics').addEventListener('click', function () {
      var nextVal = !appState.settings.hapticsEnabled;
      global.NativeBridge.updateSetting('hapticsEnabled', String(nextVal)).then(function (res) {
        if (res.settings) appState.settings = res.settings;
        applySettingsToUi();
        if (nextVal) global.NativeBridge.triggerHaptic('tap');
      });
    });

    $('selectModelPreset').addEventListener('change', function (ev) {
      var val = ev.target.value;
      var customWrap = $('customModelWrap');
      var inputEl = $('inputModelName');
      if (val === 'custom') {
        customWrap.classList.remove('hidden');
        if (MODEL_PRESETS.indexOf(inputEl.value.trim()) !== -1) {
          inputEl.value = '';
        }
        inputEl.focus();
      } else {
        customWrap.classList.add('hidden');
        inputEl.value = val;
      }
      if (global.SFX) global.SFX.tap();
    });

    $('btnSaveApi').addEventListener('click', function () {
      var rawKey = ($('inputApiKey').value || '').trim();
      var modelName = getSelectedModelName();
      var keepExisting = rawKey.length === 0 && appState.settings.hasApiKey;
      global.NativeBridge.saveApiConfig(rawKey, modelName, keepExisting).then(function (res) {
        if (res.settings) appState.settings = res.settings;
        $('inputApiKey').value = '';
        applySettingsToUi();
        showApiStatus(res.ok, res.message || 'Saved.');
      });
    });

    $('btnTestApi').addEventListener('click', function () {
      var candidateKey = ($('inputApiKey').value || '').trim();
      var candidateModel = getSelectedModelName();
      showApiStatus(true, 'Testing connection to Gemini...');
      global.NativeBridge.testApiKey(candidateKey, candidateModel).then(function (res) {
        showApiStatus(Boolean(res.ok), res.message || 'Test completed.');
      }).catch(function (err) {
        showApiStatus(false, (err && err.message) ? err.message : 'Test failed.');
      });
    });

    $('btnClearApi').addEventListener('click', function () {
      global.NativeBridge.clearApiKey().then(function (res) {
        if (res.settings) appState.settings = res.settings;
        $('inputApiKey').value = '';
        applySettingsToUi();
        showApiStatus(true, 'API key removed from encrypted storage.');
      });
    });

    $('btnExportBackup').addEventListener('click', function () { global.NativeBridge.exportBackup(); });
    $('btnImportBackup').addEventListener('click', function () { global.NativeBridge.importBackup(); });

    $('btnClearAiCache').addEventListener('click', function () {
      askConfirm(
        'Clear AI Cache?',
        'This deletes AI-forged elements and cached AI recipes. Your classic discoveries, secrets, profile, and claimed medals remain intact.',
        'Clear AI Cache',
        true,
        function () {
          global.NativeBridge.clearAiCache().then(function (res) {
            if (res.bootstrap) hydrateBootstrap(res.bootstrap);
            showToast('Cleared ' + (res.removedCount || 0) + ' AI-forged elements.');
          });
        }
      );
    });

    $('btnResetProgress').addEventListener('click', function () {
      askConfirm(
        'Reset All Progress?',
        'This erases all discoveries, recipes, secrets, medals, Hex Forge slots, and unlocks your nickname. Your encrypted API key is kept.',
        'Reset Everything',
        true,
        function () {
          global.NativeBridge.resetProgress().then(function (res) {
            if (res.bootstrap) hydrateBootstrap(res.bootstrap);
            closeAllModals();
            showToast('Lab progress reset to starter elements.');
          });
        }
      );
    });

    $('btnCheckUpdate').addEventListener('click', function () {
      $('updateStatusText').textContent = 'Checking GitHub Releases...';
      global.NativeBridge.checkForUpdates().then(function (res) {
        if (!res.ok) {
          $('updateStatusText').textContent = res.message || 'Could not check for updates.';
          return;
        }
        if (res.hasUpdate) {
          appState.updateInfo = res;
          $('updateStatusText').textContent = 'New version v' + res.latestVersion + ' available! ' + (res.releaseNotes || '');
          $('btnDownloadUpdate').classList.remove('hidden');
          $('btnOpenUpdateBrowser').classList.remove('hidden');
        } else {
          $('updateStatusText').textContent = res.message || ('You are on the latest version (v' + appState.appVersion + ').');
          $('btnDownloadUpdate').classList.add('hidden');
          $('btnInstallUpdate').classList.add('hidden');
        }
      }).catch(function () {
        $('updateStatusText').textContent = 'Could not reach GitHub. Check your internet.';
      });
    });

    $('btnDownloadUpdate').addEventListener('click', function () {
      if (!appState.updateInfo || !appState.updateInfo.downloadUrl) return;
      global.NativeBridge.startUpdateDownload(
        appState.updateInfo.downloadUrl,
        appState.updateInfo.latestVersion || 'latest'
      ).then(function (res) {
        if (res.ok) {
          applyUpdateProgress({ state: 'downloading', progress: 0, message: res.message || 'Starting background download...' });
        } else {
          applyUpdateProgress({ state: 'error', message: res.message || 'Could not start download.' });
        }
      });
    });

    $('btnInstallUpdate').addEventListener('click', function () {
      global.NativeBridge.installDownloadedApk().then(function (res) {
        if (!res.ok) {
          showToast(res.message || 'Allow Install Unknown Apps to install APK.', { kind: 'warn' });
        }
      });
    });

    $('btnOpenUpdateBrowser').addEventListener('click', function () {
      var url = (appState.updateInfo && appState.updateInfo.downloadUrl)
        ? appState.updateInfo.downloadUrl
        : 'https://github.com/MuzRC/ALKImiaMY/releases';
      global.NativeBridge.openUrlInBrowser(url);
    });

    $('btnPermInstall').addEventListener('click', function () { global.NativeBridge.requestInstallPermission(); });
    $('btnPermNotif').addEventListener('click', function () { global.NativeBridge.requestNotificationPermission(); });
    $('btnPermBattery').addEventListener('click', function () { global.NativeBridge.requestIgnoreBatteryOptimization(); });

    global.addEventListener('resize', function () {
      if (forge) forge.layout();
    }, { passive: true });
  }

  function bindSegmentedControl(containerId, settingKey) {
    var box = $(containerId);
    if (!box) return;
    var buttons = box.querySelectorAll('.seg-btn');
    for (var i = 0; i < buttons.length; i++) {
      buttons[i].addEventListener('click', function (ev) {
        var val = ev.currentTarget.getAttribute('data-value');
        if (global.SFX) global.SFX.tap();
        global.NativeBridge.updateSetting(settingKey, val).then(function (res) {
          if (res.settings) appState.settings = res.settings;
          applySettingsToUi();
        });
      });
    }
  }

  function showApiStatus(ok, message) {
    var el = $('apiTestResult');
    el.className = 'status-banner ' + (ok ? 'ok' : 'err');
    el.textContent = message;
  }

  function bindDrawerResize() {
    var handle = $('drawerHandle');
    var drawer = $('drawerSection');
    var playArea = $('playArea');
    if (!handle || !drawer || !playArea) return;

    handle.addEventListener('pointerdown', function (ev) {
      ev.preventDefault();
      var startY = ev.clientY;
      var startH = drawer.getBoundingClientRect().height;
      var totalH = playArea.getBoundingClientRect().height;

      function onMove(moveEv) {
        var delta = startY - moveEv.clientY;
        var nextH = Math.max(190, Math.min(totalH * 0.62, startH + delta));
        drawer.style.flex = '0 0 ' + Math.round(nextH) + 'px';
        if (forge) forge.layout();
      }

      function onUp() {
        global.removeEventListener('pointermove', onMove);
        global.removeEventListener('pointerup', onUp);
        global.removeEventListener('pointercancel', onUp);
        if (forge) forge.layout();
        if (global.Scene3D && typeof global.Scene3D.resize === 'function') {
          global.Scene3D.resize();
        }
      }

      global.addEventListener('pointermove', onMove);
      global.addEventListener('pointerup', onUp);
      global.addEventListener('pointercancel', onUp);
    });
  }

  function hydrateBootstrap(data) {
    appState.elementsMap.clear();
    var elements = data.elements || [];
    for (var i = 0; i < elements.length; i++) {
      appState.elementsMap.set(elements[i].id, elements[i]);
    }
    if (data.profile) appState.profile = data.profile;
    if (data.medals) appState.medals = data.medals;
    if (data.secrets) appState.secretsData = data.secrets;
    if (data.settings) appState.settings = data.settings;
    if (data.permissions) appState.permissions = data.permissions;
    if (data.appVersion) {
      appState.appVersion = data.appVersion;
      $('settingsVersionBadge').textContent = 'v' + data.appVersion;
    }

    applySettingsToUi();
    renderTopBarProfile();
    renderDrawer();
    renderPermissions();
    forge.restoreWorkspace(data.workspace || []);
    forge.layout();
    if (data.updateStatus) applyUpdateProgress(data.updateStatus);
  }

  function registerNativeEvents() {
    global.NativeBridge.onEvent('settingsUpdated', function (settings) {
      if (!settings) return;
      appState.settings = settings;
      applySettingsToUi();
    });

    global.NativeBridge.onEvent('permissionsUpdated', function (perms) {
      if (!perms) return;
      appState.permissions = perms;
      renderPermissions();
    });

    global.NativeBridge.onEvent('backupExported', function (res) {
      showToast((res && res.message) ? res.message : 'Backup saved.', {
        kind: (res && res.ok) ? 'discovery' : 'warn'
      });
    });

    global.NativeBridge.onEvent('backupImported', function (res) {
      if (res && res.ok && res.bootstrap) {
        hydrateBootstrap(res.bootstrap);
        closeAllModals();
        showToast('Backup restored (' + (res.restoredElements || 0) + ' elements)!', { kind: 'discovery' });
      } else {
        showToast((res && res.message) ? res.message : 'Backup import failed.', { kind: 'warn' });
      }
    });

    global.NativeBridge.onEvent('updateProgress', function (payload) {
      applyUpdateProgress(payload);
    });
  }

  global.__handleBackPress = function () {
    var openId = hasOpenModal();
    if (openId) {
      closeModal(openId);
      return true;
    }
    if (!$('hintBanner').classList.contains('hidden')) {
      $('hintBanner').classList.add('hidden');
      return true;
    }
    return false;
  };

  global.__onAppPause = function () {
    if (forge) forge.saveNow();
    if (global.Scene3D && typeof global.Scene3D.setPaused === 'function') {
      global.Scene3D.setPaused(true);
    }
  };

  global.__onAppResume = function () {
    if (global.Scene3D && typeof global.Scene3D.setPaused === 'function') {
      global.Scene3D.setPaused(false);
    }
    if (forge) forge.layout();
  };

  function boot() {
    forge = global.createHexForgeManager({
      workbenchEl: $('workbenchSection'),
      stageEl: $('hexForgeStage'),
      outerLayerEl: $('hexOuterSlots'),
      linksSvgEl: $('hexLinksSvg'),
      centerSlotEl: $('hexCenterSlot'),
      centerContentEl: $('hexCenterContent'),
      statusTextEl: $('hexStatusText'),
      mixStripBtnEl: $('btnMixAction'),
      dragLayerEl: $('dragLayer'),
      trashEl: $('btnTrash'),
      getElementById: function (id) { return appState.elementsMap.get(id); },
      onTriggerMix: handleTriggerMix,
      onSlotsFull: function () {
        showToast('All 6 slots full — drag a chip onto any slot to replace it.');
      },
      onWorkspaceChanged: function (items) {
        global.NativeBridge.saveWorkspace(items);
      }
    });

    bindUiEvents();
    registerNativeEvents();

    if (global.Scene3D && typeof global.Scene3D.init === 'function') {
      global.Scene3D.init($('bgCanvas'), {
        theme: appState.settings.theme,
        quality: appState.settings.graphicsQuality
      });
    }

    if (global.NativeBridge.isAvailable()) {
      global.NativeBridge.getBootstrapState().then(function (data) {
        hydrateBootstrap(data);
      }).catch(function (err) {
        showToast((err && err.message) ? err.message : 'Failed to initialize Hex Forge.', { kind: 'warn' });
      });
    }
  }

  document.addEventListener('DOMContentLoaded', boot);
})(window);
