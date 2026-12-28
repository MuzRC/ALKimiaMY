(function (global) {
  'use strict';

  var reqCounter = 0;
  var pending = {};
  var eventListeners = {};

  function nextReqId() {
    reqCounter += 1;
    return 'req_' + Date.now() + '_' + reqCounter;
  }

  function hasNative() {
    return typeof global.AndroidBridge !== 'undefined' && global.AndroidBridge !== null;
  }

  function invokeAsync(methodName, args, timeoutMs) {
    return new Promise(function (resolve, reject) {
      if (!hasNative() || typeof global.AndroidBridge[methodName] !== 'function') {
        reject(new Error('Native bridge method unavailable: ' + methodName));
        return;
      }
      var id = nextReqId();
      var limit = timeoutMs || 28000;
      var timer = setTimeout(function () {
        if (pending[id]) {
          delete pending[id];
          reject(new Error('Request timed out: ' + methodName));
        }
      }, limit);

      pending[id] = {
        resolve: resolve,
        reject: reject,
        timer: timer
      };

      try {
        var callArgs = [id].concat(args || []);
        global.AndroidBridge[methodName].apply(global.AndroidBridge, callArgs);
      } catch (err) {
        clearTimeout(timer);
        delete pending[id];
        reject(err);
      }
    });
  }

  function invokeFireAndForget(methodName, args) {
    if (!hasNative() || typeof global.AndroidBridge[methodName] !== 'function') {
      return;
    }
    try {
      global.AndroidBridge[methodName].apply(global.AndroidBridge, args || []);
    } catch (_e) {
      // Ignore bridge fire-and-forget failures
    }
  }

  global.__onNativeResponse = function (requestId, payload) {
    var entry = pending[requestId];
    if (!entry) return;
    clearTimeout(entry.timer);
    delete pending[requestId];
    entry.resolve(payload);
  };

  global.__onNativeEvent = function (eventName, payload) {
    var list = eventListeners[eventName];
    if (!list) return;
    for (var i = 0; i < list.length; i++) {
      try {
        list[i](payload);
      } catch (_e) {
        // Keep other listeners running
      }
    }
  };

  var NativeBridge = {
    isAvailable: hasNative,

    onEvent: function (eventName, handler) {
      if (!eventListeners[eventName]) {
        eventListeners[eventName] = [];
      }
      eventListeners[eventName].push(handler);
    },

    getBootstrapState: function () { return invokeAsync('getBootstrapState', []); },
    getProfileAndMedals: function () { return invokeAsync('getProfileAndMedals', []); },
    getSecretGrimoire: function () { return invokeAsync('getSecretGrimoire', []); },
    // 48s timeout for craft calls so Kotlin's retry + 25s read timeout completes cleanly
    craft: function (idA, idB) { return invokeAsync('craft', [String(idA), String(idB)], 48000); },
    craftMany: function (idsArray) { return invokeAsync('craftMany', [JSON.stringify(idsArray || [])], 48000); },
    getHint: function () { return invokeAsync('getHint', []); },
    getElementRecipes: function (elementId) { return invokeAsync('getElementRecipes', [String(elementId)]); },
    saveWorkspace: function (itemsArray) { invokeFireAndForget('saveWorkspace', [JSON.stringify(itemsArray || [])]); },
    recordSweep: function () { return invokeAsync('recordSweep', []); },
    lockNickname: function (rawName) { return invokeAsync('lockNickname', [String(rawName || '')]); },
    setAvatar: function (avatarId) { return invokeAsync('setAvatar', [String(avatarId)]); },
    setFrame: function (frameId) { return invokeAsync('setFrame', [String(frameId)]); },
    claimMedal: function (achievementId) { return invokeAsync('claimMedal', [String(achievementId)]); },
    claimAllMedals: function () { return invokeAsync('claimAllMedals', []); },
    updateSetting: function (key, value) { return invokeAsync('updateSetting', [String(key), String(value)]); },
    saveApiConfig: function (apiKey, modelName, keepExistingKey) {
      return invokeAsync('saveApiConfig', [String(apiKey || ''), String(modelName || ''), Boolean(keepExistingKey)]);
    },
    clearApiKey: function () { return invokeAsync('clearApiKey', []); },
    testApiKey: function (candidateKey, candidateModel) {
      return invokeAsync('testApiKey', [String(candidateKey || ''), String(candidateModel || '')], 30000);
    },
    clearAiCache: function () { return invokeAsync('clearAiCache', []); },
    resetProgress: function () { return invokeAsync('resetProgress', []); },
    exportBackup: function () { invokeFireAndForget('exportBackup', []); },
    importBackup: function () { invokeFireAndForget('importBackup', []); },
    shareLabCard: function (summaryText) { invokeFireAndForget('shareLabCard', [String(summaryText || '')]); },
    triggerHaptic: function (type) { invokeFireAndForget('triggerHaptic', [String(type || 'tap')]); },
    checkForUpdates: function () { return invokeAsync('checkForUpdates', []); },
    startUpdateDownload: function (downloadUrl, versionName) {
      return invokeAsync('startUpdateDownload', [String(downloadUrl), String(versionName)]);
    },
    installDownloadedApk: function () { return invokeAsync('installDownloadedApk', []); },
    openUrlInBrowser: function (url) { invokeFireAndForget('openUrlInBrowser', [String(url || '')]); },
    requestInstallPermission: function () { invokeFireAndForget('requestInstallPermission', []); },
    requestNotificationPermission: function () { invokeFireAndForget('requestNotificationPermission', []); },
    requestIgnoreBatteryOptimization: function () { invokeFireAndForget('requestIgnoreBatteryOptimization', []); },
    getPermissionStatus: function () { return invokeAsync('getPermissionStatus', []); }
  };

  global.NativeBridge = NativeBridge;
})(window);
