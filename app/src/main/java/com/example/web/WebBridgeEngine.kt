package com.example.web

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

data class WebBridgeResult(
    val ok: Boolean,
    val message: String,
    val extractedText: String = ""
)

@JsonClass(generateAdapter = true)
data class WebDomDetectionResult(
    val hasInput: Boolean = false,
    val hasSendButton: Boolean = false,
    val hasResponseContainer: Boolean = false,
    val detectedInputSelector: String = "",
    val detectedSendSelector: String = "",
    val detectedResponseSelector: String = "",
    val pageUrl: String = ""
)

@JsonClass(generateAdapter = true)
data class WebTurnEvent(
    val turnId: String = "",
    val status: String = "",
    val text: String = "",
    val message: String = "",
    val detectedInputSelector: String = "",
    val detectedSendSelector: String = "",
    val detectedResponseSelector: String = ""
)

@JsonClass(generateAdapter = true)
internal data class BridgeJsonPayload(
    val ok: Boolean = false,
    val message: String = "",
    val text: String = ""
)

object WebBridgeEngine {

    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val payloadAdapter = moshi.adapter(BridgeJsonPayload::class.java)
    private val domDetectionAdapter = moshi.adapter(WebDomDetectionResult::class.java)
    private val webTurnEventAdapter = moshi.adapter(WebTurnEvent::class.java)
    private val stringAdapter = moshi.adapter(String::class.java)

    internal fun quoteJsString(value: String): String = stringAdapter.toJson(value)

    private const val SHADOW_DOM_HELPERS = """
        function querySelectorAllDeep(selector, root) {
          var results = [];
          if (!selector) return results;
          var scope = root || document;
          try {
            var direct = scope.querySelectorAll(selector);
            for (var i = 0; i < direct.length; i++) results.push(direct[i]);
          } catch (e) {}
          var all = scope.querySelectorAll ? scope.querySelectorAll('*') : [];
          for (var j = 0; j < all.length; j++) {
            if (all[j].shadowRoot) {
              var nested = querySelectorAllDeep(selector, all[j].shadowRoot);
              for (var k = 0; k < nested.length; k++) results.push(nested[k]);
            }
          }
          return results;
        }
        function querySelectorDeep(selector) {
          var all = querySelectorAllDeep(selector, document);
          return all.length > 0 ? all[0] : null;
        }
        function isVisibleEl(el) {
          if (!el) return false;
          var style = window.getComputedStyle(el);
          if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
          var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 1, height: 1 };
          return rect.width > 0 && rect.height > 0;
        }
    """

    fun buildInjectAndSendScript(
        prompt: String,
        inputSelector: String,
        sendButtonSelector: String,
        customSendScript: String = ""
    ): String {
        val quotedPrompt = quoteJsString(prompt)
        val quotedInputSel = quoteJsString(inputSelector.trim())
        val quotedBtnSel = quoteJsString(sendButtonSelector.trim())
        val trimmedCustom = customSendScript.trim()

        if (trimmedCustom.isNotEmpty()) {
            return """
                (function() {
                  try {
                    var NEXUS_PROMPT = $quotedPrompt;
                    $SHADOW_DOM_HELPERS
                    var customResult = (function() {
                      $trimmedCustom
                    })();
                    var msg = (typeof customResult === 'string' && customResult.length > 0)
                      ? customResult
                      : "Custom-Send-Skript ausgeführt.";
                    return JSON.stringify({ ok: true, message: msg });
                  } catch (err) {
                    return JSON.stringify({ ok: false, message: "Custom-Send JS-Fehler: " + (err && err.message ? err.message : String(err)) });
                  }
                })();
            """.trimIndent()
        }

        return """
            (function() {
              try {
                var promptText = $quotedPrompt;
                var customInputSel = $quotedInputSel;
                var customBtnSel = $quotedBtnSel;
                $SHADOW_DOM_HELPERS

                var inputEl = null;
                if (customInputSel.length > 0) {
                  var customInputs = querySelectorAllDeep(customInputSel, document);
                  for (var ci = 0; ci < customInputs.length; ci++) {
                    if (isVisibleEl(customInputs[ci]) && !customInputs[ci].disabled && !customInputs[ci].readOnly) {
                      inputEl = customInputs[ci];
                      break;
                    }
                  }
                  if (!inputEl && customInputs.length > 0) inputEl = customInputs[0];
                }
                if (!inputEl) {
                  var candidates = querySelectorAllDeep('textarea, [contenteditable="true"][role="textbox"], [contenteditable="true"], input[type="text"], input[type="search"], input:not([type])', document);
                  for (var i = 0; i < candidates.length; i++) {
                    if (isVisibleEl(candidates[i]) && !candidates[i].disabled && !candidates[i].readOnly) {
                      inputEl = candidates[i];
                      break;
                    }
                  }
                }

                if (!inputEl) {
                  return JSON.stringify({ ok: false, message: "Kein sichtbares Eingabefeld gefunden. Tippe auf Fadenkreuz-Picker oder passe den Selektor an." });
                }

                inputEl.focus();
                var tag = (inputEl.tagName || '').toLowerCase();
                if (tag === 'textarea' || tag === 'input') {
                  var proto = tag === 'textarea' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                  var descriptor = Object.getOwnPropertyDescriptor(proto, 'value');
                  if (descriptor && descriptor.set) {
                    descriptor.set.call(inputEl, promptText);
                  } else {
                    inputEl.value = promptText;
                  }
                  inputEl.dispatchEvent(new Event('input', { bubbles: true }));
                  inputEl.dispatchEvent(new Event('change', { bubbles: true }));
                } else {
                  try {
                    var range = document.createRange();
                    range.selectNodeContents(inputEl);
                    var sel = window.getSelection();
                    sel.removeAllRanges();
                    sel.addRange(range);
                    var inserted = document.execCommand && document.execCommand('insertText', false, promptText);
                    if (!inserted || (inputEl.innerText || '').trim().length === 0) {
                      inputEl.innerText = promptText;
                      inputEl.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, data: promptText, inputType: 'insertText' }));
                    }
                  } catch (ceErr) {
                    inputEl.innerText = promptText;
                    inputEl.dispatchEvent(new Event('input', { bubbles: true }));
                  }
                }

                var sendBtn = null;
                if (customBtnSel.length > 0) {
                  var customBtns = querySelectorAllDeep(customBtnSel, document);
                  for (var cb = 0; cb < customBtns.length; cb++) {
                    if (isVisibleEl(customBtns[cb]) && !customBtns[cb].disabled) {
                      sendBtn = customBtns[cb];
                      break;
                    }
                  }
                }
                if (!sendBtn) {
                  var btnSelectors = [
                    'button[type="submit"]',
                    'button[data-testid*="send" i]',
                    'button[aria-label*="send" i]',
                    'button[aria-label*="senden" i]',
                    'button[title*="send" i]',
                    'button[title*="senden" i]'
                  ];
                  for (var s = 0; s < btnSelectors.length; s++) {
                    var foundList = querySelectorAllDeep(btnSelectors[s], document);
                    for (var fl = 0; fl < foundList.length; fl++) {
                      if (isVisibleEl(foundList[fl]) && !foundList[fl].disabled) {
                        sendBtn = foundList[fl];
                        break;
                      }
                    }
                    if (sendBtn) break;
                  }
                }

                if (sendBtn && !sendBtn.disabled) {
                  setTimeout(function() { sendBtn.click(); }, 90);
                  return JSON.stringify({ ok: true, message: "Prompt eingefügt & Senden-Button ausgelöst." });
                } else {
                  var enterDown = new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true });
                  var enterUp = new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true });
                  inputEl.dispatchEvent(enterDown);
                  inputEl.dispatchEvent(enterUp);
                  if (inputEl.form && typeof inputEl.form.requestSubmit === 'function') {
                    inputEl.form.requestSubmit();
                  }
                  return JSON.stringify({ ok: true, message: "Prompt eingefügt & Enter-Ereignis gesendet." });
                }
              } catch (err) {
                return JSON.stringify({ ok: false, message: "JS-Fehler: " + (err && err.message ? err.message : String(err)) });
              }
            })();
        """.trimIndent()
    }

    fun buildExtractReplyScript(
        responseSelector: String,
        customExtractScript: String = ""
    ): String {
        val quotedRespSel = quoteJsString(responseSelector.trim())
        val trimmedCustom = customExtractScript.trim()

        if (trimmedCustom.isNotEmpty()) {
            return """
                (function() {
                  try {
                    $SHADOW_DOM_HELPERS
                    var out = (function() {
                      $trimmedCustom
                    })();
                    var str = out == null ? "" : String(out).trim();
                    if (!str) {
                      return JSON.stringify({ ok: false, message: "Custom-Extract hat keinen Text geliefert.", text: "" });
                    }
                    return JSON.stringify({ ok: true, message: "Antwort per Custom-Extract erfasst.", text: str });
                  } catch (err) {
                    return JSON.stringify({ ok: false, message: "Custom-Extract JS-Fehler: " + (err && err.message ? err.message : String(err)), text: "" });
                  }
                })();
            """.trimIndent()
        }

        return """
            (function() {
              try {
                var customSel = $quotedRespSel;
                $SHADOW_DOM_HELPERS
                var text = "";

                if (customSel.length > 0) {
                  var matched = querySelectorAllDeep(customSel, document);
                  for (var i = matched.length - 1; i >= 0; i--) {
                    var candidate = (matched[i].innerText || matched[i].textContent || "").trim();
                    if (candidate.length > 0) {
                      text = candidate;
                      break;
                    }
                  }
                }

                if (!text) {
                  var fallbackSelectors = [
                    '[data-message-author-role="assistant"]',
                    '[data-role="assistant"]',
                    '.markdown-body',
                    '.prose',
                    '[class*="assistant"]',
                    '[class*="bot-message"]',
                    'article',
                    'main p'
                  ];
                  for (var s = 0; s < fallbackSelectors.length; s++) {
                    var nodes = querySelectorAllDeep(fallbackSelectors[s], document);
                    for (var j = nodes.length - 1; j >= 0; j--) {
                      var t = (nodes[j].innerText || nodes[j].textContent || "").trim();
                      if (t.length > 2) {
                        text = t;
                        break;
                      }
                    }
                    if (text) break;
                  }
                }

                if (!text) {
                  return JSON.stringify({ ok: false, message: "Keine Antwort gefunden. Optional Antwort-Selektor definieren.", text: "" });
                }
                return JSON.stringify({ ok: true, message: "Antwort erfolgreich ausgelesen.", text: text });
              } catch (err) {
                return JSON.stringify({ ok: false, message: "JS-Fehler: " + (err && err.message ? err.message : String(err)), text: "" });
              }
            })();
        """.trimIndent()
    }

    fun buildArbitraryJsScript(rawCode: String): String {
        val trimmed = rawCode.trim()
        return """
            (function() {
              var origLog = console.log;
              var origErr = console.error;
              var capturedLogs = [];
              console.log = function() {
                var line = Array.prototype.slice.call(arguments).map(function(a) {
                  try { return typeof a === 'object' ? JSON.stringify(a) : String(a); } catch (e) { return String(a); }
                }).join(' ');
                capturedLogs.push(line);
                if (window.NexusBridge && window.NexusBridge.onConsoleOutput) {
                  window.NexusBridge.onConsoleOutput('LOG', line);
                }
                if (origLog) origLog.apply(console, arguments);
              };
              console.error = function() {
                var line = Array.prototype.slice.call(arguments).map(function(a) { return String(a); }).join(' ');
                capturedLogs.push('[ERR] ' + line);
                if (window.NexusBridge && window.NexusBridge.onConsoleOutput) {
                  window.NexusBridge.onConsoleOutput('ERR', line);
                }
                if (origErr) origErr.apply(console, arguments);
              };
              try {
                $SHADOW_DOM_HELPERS
                var result = (function() {
                  $trimmed
                })();
                var outText = "";
                if (result !== undefined) {
                  outText = (typeof result === 'object') ? JSON.stringify(result, null, 2) : String(result);
                } else if (capturedLogs.length > 0) {
                  outText = capturedLogs.join('\n');
                }
                return JSON.stringify({ ok: true, message: "JS ausgeführt", text: outText });
              } catch (err) {
                var errMsg = (err && err.message ? err.message : String(err));
                if (window.NexusBridge && window.NexusBridge.onConsoleOutput) {
                  window.NexusBridge.onConsoleOutput('ERR', errMsg);
                }
                return JSON.stringify({ ok: false, message: "JS-Fehler: " + errMsg, text: "" });
              } finally {
                console.log = origLog;
                console.error = origErr;
              }
            })();
        """.trimIndent()
    }

    fun buildDomInspectorScript(): String {
        return """
            (function() {
              try {
                $SHADOW_DOM_HELPERS
                function describeSel(el) {
                  if (!el) return '';
                  if (el.id) return '#' + el.id;
                  var testId = el.getAttribute && el.getAttribute('data-testid');
                  if (testId) return '[data-testid="' + testId + '"]';
                  var tag = (el.tagName || '').toLowerCase();
                  var cls = (el.className && typeof el.className === 'string')
                    ? el.className.trim().split(/\s+/).slice(0, 2).filter(function(c){ return c && c.indexOf(':') === -1; }).join('.')
                    : '';
                  return cls ? (tag + '.' + cls) : tag;
                }
                var inputs = querySelectorAllDeep('textarea, [contenteditable="true"], input[type="text"]', document).filter(isVisibleEl);
                var buttons = querySelectorAllDeep('button[type="submit"], button[aria-label*="send" i], button[data-testid*="send" i], button', document).filter(isVisibleEl);
                var responses = querySelectorAllDeep('[data-message-author-role="assistant"], [class*="assistant"], .prose, .markdown-body, article', document);

                var lines = [];
                lines.push('URL: ' + location.href);
                lines.push('Eingaben (' + inputs.length + '): ' + inputs.slice(0, 4).map(describeSel).join(', '));
                lines.push('Buttons (' + buttons.length + '): ' + buttons.slice(0, 5).map(function(b) {
                  var lbl = (b.innerText || b.getAttribute('aria-label') || '').trim().slice(0, 20);
                  return describeSel(b) + (lbl ? ' ("' + lbl + '")' : '');
                }).join(', '));
                lines.push('Antwort-Knoten (' + responses.length + '): ' + responses.slice(-3).map(describeSel).join(', '));
                var report = lines.join('\n');
                if (window.NexusBridge && window.NexusBridge.onConsoleOutput) {
                  window.NexusBridge.onConsoleOutput('DOM', report);
                }
                return JSON.stringify({ ok: true, message: "DOM-Inspektion abgeschlossen", text: report });
              } catch (err) {
                return JSON.stringify({ ok: false, message: "DOM-Inspektor Fehler: " + (err && err.message ? err.message : String(err)), text: "" });
              }
            })();
        """.trimIndent()
    }

    fun buildMutationWatcherScript(responseSelector: String): String {
        val quotedSel = quoteJsString(responseSelector.trim())
        return """
            (function() {
              try {
                if (window.__nexusMutationObserver) {
                  window.__nexusMutationObserver.disconnect();
                }
                if (window.__nexusWatchTimer) {
                  clearTimeout(window.__nexusWatchTimer);
                }
                $SHADOW_DOM_HELPERS
                var customSel = $quotedSel;
                window.__nexusLastObserved = window.__nexusLastObserved || '';

                function isGeneratingNow() {
                  var stopBtns = querySelectorAllDeep('button[aria-label*="stop" i], button[data-testid*="stop" i], [aria-busy="true"], .typing-indicator', document);
                  for (var i = 0; i < stopBtns.length; i++) {
                    if (isVisibleEl(stopBtns[i])) return true;
                  }
                  return false;
                }

                function readLatestReply() {
                  var text = '';
                  if (customSel.length > 0) {
                    var matched = querySelectorAllDeep(customSel, document);
                    for (var i = matched.length - 1; i >= 0; i--) {
                      var c = (matched[i].innerText || matched[i].textContent || '').trim();
                      if (c.length > 2) { text = c; break; }
                    }
                  }
                  if (!text) {
                    var fallbacks = ['[data-message-author-role="assistant"]', '[data-role="assistant"]', '.markdown-body', '.prose', '[class*="assistant"]', 'article'];
                    for (var s = 0; s < fallbacks.length; s++) {
                      var nodes = querySelectorAllDeep(fallbacks[s], document);
                      for (var j = nodes.length - 1; j >= 0; j--) {
                        var t = (nodes[j].innerText || nodes[j].textContent || '').trim();
                        if (t.length > 4) { text = t; break; }
                      }
                      if (text) break;
                    }
                  }
                  return text;
                }

                var observer = new MutationObserver(function() {
                  if (window.__nexusWatchTimer) clearTimeout(window.__nexusWatchTimer);
                  window.__nexusWatchTimer = setTimeout(function() {
                    if (isGeneratingNow()) return;
                    var latest = readLatestReply();
                    if (latest && latest.length > 4 && latest !== window.__nexusLastObserved) {
                      window.__nexusLastObserved = latest;
                      if (window.NexusBridge && window.NexusBridge.onReplyObserved) {
                        window.NexusBridge.onReplyObserved(latest);
                      }
                    }
                  }, 1250);
                });

                if (document.body) {
                  observer.observe(document.body, { childList: true, subtree: true, characterData: true });
                  window.__nexusMutationObserver = observer;
                }
                return JSON.stringify({ ok: true, message: "Auto-Watch aktiviert" });
              } catch (err) {
                return JSON.stringify({ ok: false, message: "Auto-Watch Fehler: " + (err && err.message ? err.message : String(err)) });
              }
            })();
        """.trimIndent()
    }

    fun buildStopWatcherScript(): String {
        return """
            (function() {
              try {
                if (window.__nexusMutationObserver) {
                  window.__nexusMutationObserver.disconnect();
                  window.__nexusMutationObserver = null;
                }
                if (window.__nexusWatchTimer) {
                  clearTimeout(window.__nexusWatchTimer);
                  window.__nexusWatchTimer = null;
                }
                return JSON.stringify({ ok: true, message: "Auto-Watch gestoppt" });
              } catch (err) {
                return JSON.stringify({ ok: false, message: "Fehler beim Stoppen: " + err });
              }
            })();
        """.trimIndent()
    }

    fun buildElementPickerScript(targetRole: String): String {
        val quotedRole = quoteJsString(targetRole)
        return """
            (function() {
              try {
                if (window.__nexusPickerCleanup) {
                  window.__nexusPickerCleanup();
                }
                var role = $quotedRole;
                var banner = document.createElement('div');
                banner.id = '__nexus_picker_banner';
                banner.style.cssText = 'position:fixed;top:8px;left:50%;transform:translateX(-50%);z-index:2147483647;background:#101C2C;color:#fff;padding:8px 14px;border-radius:999px;font:600 13px sans-serif;box-shadow:0 4px 16px rgba(0,0,0,0.4);pointer-events:none;';
                banner.textContent = 'Element für "' + role + '" antippen…';
                document.body.appendChild(banner);

                function buildUniqueSelector(el) {
                  if (!el || el === document.body) return 'body';
                  if (el.id && /^[A-Za-z_][A-Za-z0-9_-]*$/.test(el.id)) return '#' + el.id;
                  var testId = el.getAttribute && el.getAttribute('data-testid');
                  if (testId) return '[data-testid="' + testId.replace(/"/g, '\\"') + '"]';
                  var aria = el.getAttribute && el.getAttribute('aria-label');
                  if (aria) return el.tagName.toLowerCase() + '[aria-label="' + aria.replace(/"/g, '\\"') + '"]';

                  var parts = [];
                  var cur = el;
                  var depth = 0;
                  while (cur && cur.nodeType === 1 && cur !== document.body && depth < 4) {
                    var part = cur.tagName.toLowerCase();
                    if (cur.className && typeof cur.className === 'string') {
                      var validCls = cur.className.trim().split(/\s+/).filter(function(c) {
                        return c && /^[A-Za-z_-][A-Za-z0-9_-]*$/.test(c) && c.length < 32;
                      }).slice(0, 2);
                      if (validCls.length > 0) part += '.' + validCls.join('.');
                    }
                    var parent = cur.parentElement;
                    if (parent) {
                      var siblings = Array.prototype.filter.call(parent.children, function(ch) {
                        return ch.tagName === cur.tagName;
                      });
                      if (siblings.length > 1) {
                        part += ':nth-of-type(' + (siblings.indexOf(cur) + 1) + ')';
                      }
                    }
                    parts.unshift(part);
                    cur = parent;
                    depth++;
                  }
                  return parts.join(' > ');
                }

                function onTap(e) {
                  e.preventDefault();
                  e.stopPropagation();
                  e.stopImmediatePropagation();
                  var target = e.target;
                  cleanup();
                  var sel = buildUniqueSelector(target);
                  var preview = (target.innerText || target.getAttribute('placeholder') || target.tagName || '').trim().slice(0, 60);
                  if (window.NexusBridge && window.NexusBridge.onElementPicked) {
                    window.NexusBridge.onElementPicked(role, sel, preview);
                  }
                  return false;
                }

                function cleanup() {
                  document.removeEventListener('click', onTap, true);
                  document.removeEventListener('touchend', onTap, true);
                  var b = document.getElementById('__nexus_picker_banner');
                  if (b && b.parentNode) b.parentNode.removeChild(b);
                  window.__nexusPickerCleanup = null;
                }

                window.__nexusPickerCleanup = cleanup;
                document.addEventListener('click', onTap, true);
                return JSON.stringify({ ok: true, message: "Element-Picker aktiv: Ziel auf der Seite antippen." });
              } catch (err) {
                return JSON.stringify({ ok: false, message: "Picker-Fehler: " + (err && err.message ? err.message : String(err)) });
              }
            })();
        """.trimIndent()
    }

    fun buildCancelElementPickerScript(): String {
        return """
            (function() {
              if (window.__nexusPickerCleanup) window.__nexusPickerCleanup();
              return JSON.stringify({ ok: true, message: "Element-Picker beendet." });
            })();
        """.trimIndent()
    }

    fun buildAutoDetectDomScript(): String {
        return """
            (function() {
              try {
                $SHADOW_DOM_HELPERS

                function buildSelector(el) {
                  if (!el || el === document.body) return '';
                  if (el.id && /^[A-Za-z_][A-Za-z0-9_-]*$/.test(el.id)) return '#' + el.id;
                  var testId = el.getAttribute && el.getAttribute('data-testid');
                  if (testId) return '[data-testid="' + testId.replace(/"/g, '\\"') + '"]';
                  var aria = el.getAttribute && el.getAttribute('aria-label');
                  if (aria) return el.tagName.toLowerCase() + '[aria-label="' + aria.replace(/"/g, '\\"') + '"]';
                  var placeholder = el.getAttribute && el.getAttribute('placeholder');
                  if (placeholder && placeholder.length < 48) {
                    return el.tagName.toLowerCase() + '[placeholder="' + placeholder.replace(/"/g, '\\"') + '"]';
                  }

                  var parts = [];
                  var cur = el;
                  var depth = 0;
                  while (cur && cur.nodeType === 1 && cur !== document.body && depth < 3) {
                    var part = cur.tagName.toLowerCase();
                    if (cur.className && typeof cur.className === 'string') {
                      var validCls = cur.className.trim().split(/\s+/).filter(function(c) {
                        return c && /^[A-Za-z_-][A-Za-z0-9_-]*$/.test(c) && c.length < 32;
                      }).slice(0, 2);
                      if (validCls.length > 0) part += '.' + validCls.join('.');
                    }
                    parts.unshift(part);
                    cur = cur.parentElement;
                    depth++;
                  }
                  return parts.join(' > ');
                }

                function pickFirstVisible(selectors, validator) {
                  for (var i = 0; i < selectors.length; i++) {
                    var nodes = querySelectorAllDeep(selectors[i], document);
                    for (var j = 0; j < nodes.length; j++) {
                      if (isVisibleEl(nodes[j]) && (!validator || validator(nodes[j]))) {
                        return nodes[j];
                      }
                    }
                  }
                  return null;
                }

                var inputEl = pickFirstVisible(
                  [
                    'textarea:not([readonly]):not([disabled])',
                    '[contenteditable="true"][role="textbox"]',
                    '[contenteditable="true"]',
                    'div[role="textbox"]',
                    'input[type="text"]:not([readonly]):not([disabled])',
                    'input[type="search"]:not([readonly]):not([disabled])'
                  ],
                  function(el) {
                    var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 100, height: 24 };
                    return rect.width >= 60 && rect.height >= 16;
                  }
                );

                var sendEl = pickFirstVisible(
                  [
                    'button[type="submit"]:not([disabled])',
                    'button[aria-label*="Send" i]:not([disabled])',
                    'button[aria-label*="Senden" i]:not([disabled])',
                    'button[data-testid*="send" i]:not([disabled])',
                    '[role="button"][aria-label*="Send" i]',
                    'form button:not([disabled])'
                  ],
                  function(el) {
                    var label = ((el.innerText || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || '')).toLowerCase();
                    if (label.indexOf('menu') !== -1 || label.indexOf('sidebar') !== -1 || label.indexOf('close') !== -1) return false;
                    return true;
                  }
                );

                var respEl = pickFirstVisible(
                  [
                    '[data-message-author-role="assistant"]',
                    '[data-role="assistant"]',
                    '[class*="assistant"]',
                    '.markdown-body',
                    '.prose',
                    'article'
                  ],
                  function(el) {
                    var txt = (el.innerText || el.textContent || '').trim();
                    return txt.length > 0;
                  }
                );

                var payload = {
                  hasInput: !!inputEl,
                  hasSendButton: !!sendEl,
                  hasResponseContainer: !!respEl,
                  detectedInputSelector: inputEl ? buildSelector(inputEl) : '',
                  detectedSendSelector: sendEl ? buildSelector(sendEl) : '',
                  detectedResponseSelector: respEl ? buildSelector(respEl) : '',
                  pageUrl: window.location ? String(window.location.href || '') : ''
                };

                var serialized = JSON.stringify(payload);
                if (window.NexusBridge && window.NexusBridge.onDomDetected) {
                  window.NexusBridge.onDomDetected(serialized);
                }
                return serialized;
              } catch (err) {
                return JSON.stringify({
                  hasInput: false,
                  hasSendButton: false,
                  hasResponseContainer: false,
                  detectedInputSelector: '',
                  detectedSendSelector: '',
                  detectedResponseSelector: '',
                  pageUrl: ''
                });
              }
            })();
        """.trimIndent()
    }

    fun parseDomDetectionJson(rawJson: String?): WebDomDetectionResult? {
        if (rawJson.isNullOrBlank() || rawJson == "null") return null
        return runCatching {
            val unescaped = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                stringAdapter.fromJson(rawJson) ?: rawJson
            } else {
                rawJson
            }
            domDetectionAdapter.fromJson(unescaped)
        }.getOrNull()
    }

    fun parseWebTurnEvent(rawJson: String?): WebTurnEvent? {
        if (rawJson.isNullOrBlank() || rawJson == "null") return null
        return runCatching {
            val unescaped = if (rawJson.startsWith("\"") && rawJson.endsWith("\"")) {
                stringAdapter.fromJson(rawJson) ?: rawJson
            } else {
                rawJson
            }
            webTurnEventAdapter.fromJson(unescaped)
        }.getOrNull()
    }

    fun buildAutonomousTurnScript(
        turnId: String,
        prompt: String,
        inputSelector: String,
        sendButtonSelector: String,
        responseSelector: String,
        customSendScript: String = "",
        customExtractScript: String = ""
    ): String {
        val qTurnId = quoteJsString(turnId)
        val qPrompt = quoteJsString(prompt)
        val qInputSel = quoteJsString(inputSelector.trim())
        val qSendSel = quoteJsString(sendButtonSelector.trim())
        val qRespSel = quoteJsString(responseSelector.trim())
        val trimmedCustomSend = customSendScript.trim()
        val trimmedCustomExtract = customExtractScript.trim()

        val customSendBlock = if (trimmedCustomSend.isNotEmpty()) {
            """
            (function() {
              var NEXUS_PROMPT = promptText;
              $trimmedCustomSend
              return true;
            })();
            """.trimIndent()
        } else {
            "false;"
        }

        val customExtractBlock = if (trimmedCustomExtract.isNotEmpty()) {
            """
            (function() {
              try {
                var out = (function() {
                  $trimmedCustomExtract
                })();
                return out == null ? '' : String(out).trim();
              } catch (e) {
                return '';
              }
            })();
            """.trimIndent()
        } else {
            "'';"
        }

        return """
            (function() {
              try {
                $SHADOW_DOM_HELPERS

                function cleanupTurn() {
                  if (window.__nexusTurnObserver) {
                    try { window.__nexusTurnObserver.disconnect(); } catch (e) {}
                    window.__nexusTurnObserver = null;
                  }
                  if (window.__nexusMutDebounce) {
                    clearTimeout(window.__nexusMutDebounce);
                    window.__nexusMutDebounce = null;
                  }
                  if (window.__nexusTurnPoll) {
                    clearInterval(window.__nexusTurnPoll);
                    window.__nexusTurnPoll = null;
                  }
                  if (window.__nexusTurnStableTimer) {
                    clearTimeout(window.__nexusTurnStableTimer);
                    window.__nexusTurnStableTimer = null;
                  }
                  if (window.__nexusTurnHardTimeout) {
                    clearTimeout(window.__nexusTurnHardTimeout);
                    window.__nexusTurnHardTimeout = null;
                  }
                  if (window.__nexusTurnRetryTimer) {
                    clearTimeout(window.__nexusTurnRetryTimer);
                    window.__nexusTurnRetryTimer = null;
                  }
                  if (window.__nexusSendWaitTimer) {
                    clearTimeout(window.__nexusSendWaitTimer);
                    window.__nexusSendWaitTimer = null;
                  }
                }

                cleanupTurn();

                var turnId = $qTurnId;
                var promptText = $qPrompt;
                var customInputSel = $qInputSel;
                var customSendSel = $qSendSel;
                var customRespSel = $qRespSel;
                window.__nexusActiveTurnId = turnId;
                var cachedRespSelector = '';

                function emitEvent(status, text, message, inSel, btnSel, outSel) {
                  if (window.__nexusActiveTurnId !== turnId) return;
                  var evt = {
                    turnId: turnId,
                    status: status,
                    text: text || '',
                    message: message || '',
                    detectedInputSelector: inSel || '',
                    detectedSendSelector: btnSel || '',
                    detectedResponseSelector: outSel || ''
                  };
                  if (window.NexusBridge && window.NexusBridge.onTurnEvent) {
                    window.NexusBridge.onTurnEvent(JSON.stringify(evt));
                  }
                }

                function collectRoots() {
                  var roots = [document];
                  try {
                    var iframes = document.querySelectorAll('iframe');
                    for (var i = 0; i < iframes.length; i++) {
                      try {
                        if (iframes[i].contentDocument) roots.push(iframes[i].contentDocument);
                      } catch (e) {}
                    }
                  } catch (e) {}
                  return roots;
                }

                function queryAllEverywhere(sel) {
                  var merged = [];
                  if (!sel) return merged;
                  var roots = collectRoots();
                  for (var r = 0; r < roots.length; r++) {
                    var found = querySelectorAllDeep(sel, roots[r]);
                    for (var k = 0; k < found.length; k++) merged.push(found[k]);
                  }
                  return merged;
                }

                function buildSelector(el) {
                  if (!el || el === document.body) return '';
                  if (el.id && /^[A-Za-z_][A-Za-z0-9_-]*$/.test(el.id)) return '#' + el.id;
                  var testId = el.getAttribute && el.getAttribute('data-testid');
                  if (testId) return '[data-testid="' + testId.replace(/"/g, '\\"') + '"]';
                  var aria = el.getAttribute && el.getAttribute('aria-label');
                  if (aria) return el.tagName.toLowerCase() + '[aria-label="' + aria.replace(/"/g, '\\"') + '"]';
                  var ph = el.getAttribute && el.getAttribute('placeholder');
                  if (ph && ph.length < 48) return el.tagName.toLowerCase() + '[placeholder="' + ph.replace(/"/g, '\\"') + '"]';
                  var parts = [];
                  var cur = el;
                  var depth = 0;
                  while (cur && cur.nodeType === 1 && cur !== document.body && depth < 3) {
                    var part = cur.tagName.toLowerCase();
                    if (cur.className && typeof cur.className === 'string') {
                      var validCls = cur.className.trim().split(/\s+/).filter(function(c) {
                        return c && /^[A-Za-z_-][A-Za-z0-9_-]*$/.test(c) && c.length < 32;
                      }).slice(0, 2);
                      if (validCls.length > 0) part += '.' + validCls.join('.');
                    }
                    parts.unshift(part);
                    cur = cur.parentElement;
                    depth++;
                  }
                  return parts.join(' > ');
                }

                function findChatInput() {
                  if (customInputSel.length > 0) {
                    var customList = queryAllEverywhere(customInputSel);
                    for (var ci = 0; ci < customList.length; ci++) {
                      var cEl = customList[ci];
                      var cType = (cEl.getAttribute && cEl.getAttribute('type') || '').toLowerCase();
                      if (isVisibleEl(cEl) && !cEl.disabled && !cEl.readOnly && cType !== 'password' && cType !== 'hidden') {
                        return cEl;
                      }
                    }
                  }
                  var selectors = [
                    'textarea:not([readonly]):not([disabled])',
                    '[contenteditable="true"][role="textbox"]',
                    '.ProseMirror[contenteditable="true"]',
                    '.ql-editor[contenteditable="true"]',
                    '[contenteditable="true"]',
                    'div[role="textbox"]',
                    'input[type="text"]:not([readonly]):not([disabled])',
                    'input:not([type]):not([readonly]):not([disabled])'
                  ];
                  var best = null;
                  var bestScore = -1;
                  for (var s = 0; s < selectors.length; s++) {
                    var nodes = queryAllEverywhere(selectors[s]);
                    for (var n = 0; n < nodes.length; n++) {
                      var el = nodes[n];
                      if (!isVisibleEl(el) || el.disabled || el.readOnly) continue;
                      var tp = (el.getAttribute && el.getAttribute('type') || '').toLowerCase();
                      if (tp === 'password' || tp === 'email' || tp === 'hidden' || tp === 'checkbox') continue;
                      var rect = el.getBoundingClientRect ? el.getBoundingClientRect() : { width: 120, height: 30, top: 200 };
                      if (rect.width < 80 || rect.height < 14) continue;
                      var hint = ((el.getAttribute('placeholder') || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.id || '')).toLowerCase();
                      var score = (rect.top || 0) + (rect.width * 0.4) - (s * 40);
                      if (hint.indexOf('search') !== -1 && hint.indexOf('ask') === -1 && hint.indexOf('chat') === -1) score -= 500;
                      if (hint.indexOf('prompt') !== -1 || hint.indexOf('message') !== -1 || hint.indexOf('chat') !== -1 || hint.indexOf('ask') !== -1 || hint.indexOf('nachricht') !== -1 || hint.indexOf('frage') !== -1) score += 350;
                      if (score > bestScore) {
                        bestScore = score;
                        best = el;
                      }
                    }
                  }
                  return best;
                }

                function findSendButton(inputEl) {
                  if (customSendSel.length > 0) {
                    var customBtns = queryAllEverywhere(customSendSel);
                    for (var cb = 0; cb < customBtns.length; cb++) {
                      if (isVisibleEl(customBtns[cb]) && !customBtns[cb].disabled) return customBtns[cb];
                    }
                  }
                  var btnSels = [
                    'button[type="submit"]:not([disabled])',
                    'button[data-testid*="send" i]:not([disabled])',
                    'button[aria-label*="send" i]:not([disabled])',
                    'button[aria-label*="senden" i]:not([disabled])',
                    'button[aria-label*="submit" i]:not([disabled])',
                    'button[title*="send" i]:not([disabled])',
                    '[role="button"][aria-label*="send" i]'
                  ];
                  for (var i = 0; i < btnSels.length; i++) {
                    var list = queryAllEverywhere(btnSels[i]);
                    for (var j = 0; j < list.length; j++) {
                      var b = list[j];
                      var lbl = ((b.innerText || '') + ' ' + (b.getAttribute('aria-label') || '') + ' ' + (b.getAttribute('title') || '')).toLowerCase();
                      if (lbl.indexOf('menu') !== -1 || lbl.indexOf('stop') !== -1 || lbl.indexOf('attach') !== -1 || lbl.indexOf('upload') !== -1) continue;
                      if (isVisibleEl(b) && !b.disabled) return b;
                    }
                  }
                  if (inputEl) {
                    var container = inputEl.closest ? (inputEl.closest('form') || inputEl.parentElement && inputEl.parentElement.parentElement) : inputEl.parentElement;
                    if (container) {
                      var localBtns = container.querySelectorAll('button:not([disabled]), [role="button"]');
                      for (var lb = localBtns.length - 1; lb >= 0; lb--) {
                        var candidate = localBtns[lb];
                        var cLbl = ((candidate.innerText || '') + ' ' + (candidate.getAttribute('aria-label') || '')).toLowerCase();
                        if (cLbl.indexOf('attach') !== -1 || cLbl.indexOf('upload') !== -1 || cLbl.indexOf('mic') !== -1 || cLbl.indexOf('image') !== -1 || cLbl.indexOf('model') !== -1 || cLbl.indexOf('close') !== -1) continue;
                        if (isVisibleEl(candidate) && !candidate.disabled) return candidate;
                      }
                    }
                  }
                  return null;
                }

                function detectBarrier() {
                  var pw = queryAllEverywhere('input[type="password"]');
                  for (var i = 0; i < pw.length; i++) {
                    if (isVisibleEl(pw[i])) return "Webseite verlangt eine Anmeldung (Passwortfeld erkannt). Bitte einmalig im Web-Tab anmelden.";
                  }
                  var cf = queryAllEverywhere('.cf-turnstile, iframe[src*="challenges.cloudflare"], [id*="captcha" i]');
                  for (var c = 0; c < cf.length; c++) {
                    if (isVisibleEl(cf[c])) return "Sicherheits-/Captcha-Prüfung erkannt. Bitte einmalig im Web-Tab bestätigen.";
                  }
                  return "";
                }

                var responseFallbacks = [
                  '[data-message-author-role="assistant"]',
                  '[data-role="assistant"]',
                  '[data-testid*="assistant" i]',
                  '[data-testid*="bot" i]',
                  '[class*="assistant" i]',
                  '[class*="bot-message" i]',
                  '[class*="ai-message" i]',
                  '.markdown-body',
                  '.prose',
                  'article'
                ];

                function isLikelyUserBubble(el) {
                  if (!el || !el.getAttribute) return false;
                  var role = (el.getAttribute('data-message-author-role') || el.getAttribute('data-role') || '').toLowerCase();
                  if (role === 'user' || role === 'human') return true;
                  var cls = (typeof el.className === 'string' ? el.className : '').toLowerCase();
                  if ((cls.indexOf('user-message') !== -1 || cls.indexOf('human-message') !== -1 || cls.indexOf('self-end') !== -1) &&
                      cls.indexOf('assistant') === -1 && cls.indexOf('bot') === -1) {
                    return true;
                  }
                  return false;
                }

                function readWithSelector(sel, inputEl, returnExactSel) {
                  if (!sel) return null;
                  var matched = queryAllEverywhere(sel);
                  for (var i = matched.length - 1; i >= 0; i--) {
                    if (inputEl && matched[i].contains && matched[i].contains(inputEl)) continue;
                    if (isLikelyUserBubble(matched[i])) continue;
                    var txt = (matched[i].innerText || matched[i].textContent || '').trim();
                    if (txt.length > 1) {
                      return { text: txt, count: matched.length, selector: returnExactSel ? sel : buildSelector(matched[i]) };
                    }
                  }
                  return null;
                }

                function captureResponseSnapshot(inputEl) {
                  var customOut = $customExtractBlock;
                  if (customOut && customOut.length > 0) {
                    return { text: customOut, count: 1, selector: customRespSel };
                  }
                  if (customRespSel.length > 0) {
                    var resCustom = readWithSelector(customRespSel, inputEl, true);
                    if (resCustom) return resCustom;
                  }
                  if (cachedRespSelector.length > 0) {
                    var resCached = readWithSelector(cachedRespSelector, inputEl, true);
                    if (resCached) return resCached;
                  }
                  for (var s = 0; s < responseFallbacks.length; s++) {
                    var resFallback = readWithSelector(responseFallbacks[s], inputEl, false);
                    if (resFallback) {
                      cachedRespSelector = responseFallbacks[s];
                      return resFallback;
                    }
                  }
                  return { text: '', count: 0, selector: '' };
                }

                function isGeneratingNow() {
                  var busy = queryAllEverywhere('button[aria-label*="stop" i], button[data-testid*="stop" i], button[title*="stop" i], [aria-busy="true"], .typing-indicator, [class*="streaming" i], .animate-pulse');
                  for (var i = 0; i < busy.length; i++) {
                    if (isVisibleEl(busy[i])) return true;
                  }
                  return false;
                }

                function runWithInput(inputEl) {
                  var baseline = captureResponseSnapshot(inputEl);
                  var detectedInSel = buildSelector(inputEl);

                  var usedCustom = $customSendBlock;
                  if (!usedCustom) {
                    inputEl.scrollIntoView && inputEl.scrollIntoView({ block: 'center', behavior: 'instant' });
                    inputEl.focus();
                    var tag = (inputEl.tagName || '').toLowerCase();
                    if (tag === 'textarea' || tag === 'input') {
                      var proto = tag === 'textarea' ? window.HTMLTextAreaElement.prototype : window.HTMLInputElement.prototype;
                      var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                      if (desc && desc.set) {
                        desc.set.call(inputEl, promptText);
                      } else {
                        inputEl.value = promptText;
                      }
                      inputEl.dispatchEvent(new Event('input', { bubbles: true }));
                      inputEl.dispatchEvent(new Event('change', { bubbles: true }));
                    } else {
                      try {
                        var range = document.createRange();
                        range.selectNodeContents(inputEl);
                        var sel = window.getSelection();
                        sel.removeAllRanges();
                        sel.addRange(range);
                        var ok = document.execCommand && document.execCommand('insertText', false, promptText);
                        if (!ok || (inputEl.innerText || '').trim().length === 0) {
                          inputEl.textContent = promptText;
                          inputEl.dispatchEvent(new InputEvent('input', { bubbles: true, cancelable: true, data: promptText, inputType: 'insertText' }));
                        }
                      } catch (ceErr) {
                        inputEl.textContent = promptText;
                        inputEl.dispatchEvent(new Event('input', { bubbles: true }));
                      }
                    }
                  }

                  var sendTries = 0;
                  function triggerSendAndObserve() {
                    if (window.__nexusActiveTurnId !== turnId) return;
                    var sendBtn = findSendButton(inputEl);
                    if (!usedCustom && (!sendBtn || sendBtn.disabled) && sendTries < 10) {
                      sendTries++;
                      window.__nexusSendWaitTimer = setTimeout(triggerSendAndObserve, 90);
                      return;
                    }
                    var detectedBtnSel = sendBtn ? buildSelector(sendBtn) : '';
                    if (!usedCustom) {
                      if (sendBtn && !sendBtn.disabled) {
                        sendBtn.click();
                      } else {
                        var kd = new KeyboardEvent('keydown', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true });
                        var ku = new KeyboardEvent('keyup', { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true });
                        inputEl.dispatchEvent(kd);
                        inputEl.dispatchEvent(ku);
                        if (inputEl.form && typeof inputEl.form.requestSubmit === 'function') {
                          inputEl.form.requestSubmit();
                        }
                      }
                    }

                    emitEvent('streaming', '', 'Prompt in ' + (document.title || 'Web-KI') + ' gesendet – warte auf Antwort…', detectedInSel, detectedBtnSel, baseline.selector);

                    var lastStreamed = '';
                    var lastChangeTime = Date.now();
                    var startTime = Date.now();

                    function evaluateReplyProgress() {
                      if (window.__nexusActiveTurnId !== turnId) return;
                      var snap = captureResponseSnapshot(inputEl);
                      var candidate = (snap.text || '').trim();
                      var promptTrim = promptText.trim();

                      if (candidate.length > 0 && candidate === promptTrim) {
                        candidate = '';
                      }
                      if (candidate.length > 0 && candidate === baseline.text && snap.count <= baseline.count) {
                        candidate = '';
                      }
                      if (candidate.length > 0 && baseline.text && candidate.indexOf(baseline.text) === 0 && candidate.length > baseline.text.length + 2) {
                        candidate = candidate.slice(baseline.text.length).trim();
                      }
                      if (candidate.length > 0 && candidate.indexOf(promptTrim) === 0 && candidate.length > promptTrim.length + 2) {
                        candidate = candidate.slice(promptTrim.length).trim();
                      }

                      if (candidate.length >= 2 && candidate !== lastStreamed) {
                        lastStreamed = candidate;
                        lastChangeTime = Date.now();
                        emitEvent('streaming', candidate, '', detectedInSel, detectedBtnSel, snap.selector);
                      }

                      var generating = isGeneratingNow();
                      var quietMs = Date.now() - lastChangeTime;
                      var totalMs = Date.now() - startTime;

                      if (lastStreamed.length >= 2) {
                        var settleDelay = generating ? 3600 : 1650;
                        if (quietMs >= settleDelay || totalMs >= 90000) {
                          cleanupTurn();
                          emitEvent('completed', lastStreamed, 'Antwort vollständig empfangen.', detectedInSel, detectedBtnSel, snap.selector);
                        }
                      } else if (totalMs >= 45000) {
                        cleanupTurn();
                        emitEvent('error', '', 'Keine Antwort von der Webseite innerhalb von 45s erkannt. Prüfe optional den Web-Tab.', detectedInSel, detectedBtnSel, '');
                      }
                    }

                    if (document.body) {
                      var observer = new MutationObserver(function() {
                        if (window.__nexusMutDebounce) return;
                        window.__nexusMutDebounce = setTimeout(function() {
                          window.__nexusMutDebounce = null;
                          evaluateReplyProgress();
                        }, 140);
                      });
                      observer.observe(document.body, { childList: true, subtree: true, characterData: true });
                      window.__nexusTurnObserver = observer;
                    }
                    window.__nexusTurnPoll = setInterval(evaluateReplyProgress, 350);
                  }

                  window.__nexusSendWaitTimer = setTimeout(triggerSendAndObserve, 80);
                }

                var attempts = 0;
                function waitForInput() {
                  if (window.__nexusActiveTurnId !== turnId) return;
                  var inputEl = findChatInput();
                  if (inputEl) {
                    runWithInput(inputEl);
                    return;
                  }
                  attempts++;
                  if (attempts === 1 || attempts >= 16) {
                    var barrier = detectBarrier();
                    if (barrier) {
                      cleanupTurn();
                      emitEvent('blocked', '', barrier, '', '', '');
                      return;
                    }
                  }
                  if (attempts >= 16) {
                    cleanupTurn();
                    emitEvent('error', '', 'Kein sichtbares KI-Textfeld gefunden. Öffne einmalig Web-KI zur Selektor-Prüfung.', '', '', '');
                    return;
                  }
                  window.__nexusTurnRetryTimer = setTimeout(waitForInput, 380);
                }

                waitForInput();
                return JSON.stringify({ ok: true, message: "Autonome Web-Bridge gestartet." });
              } catch (err) {
                return JSON.stringify({ ok: false, message: "Web-Bridge Fehler: " + (err && err.message ? err.message : String(err)) });
              }
            })();
        """.trimIndent()
    }

    fun buildStopAutonomousTurnScript(): String {
        return """
            (function() {
              try {
                $SHADOW_DOM_HELPERS
                window.__nexusActiveTurnId = null;
                if (window.__nexusTurnObserver) { window.__nexusTurnObserver.disconnect(); window.__nexusTurnObserver = null; }
                if (window.__nexusMutDebounce) { clearTimeout(window.__nexusMutDebounce); window.__nexusMutDebounce = null; }
                if (window.__nexusTurnPoll) { clearInterval(window.__nexusTurnPoll); window.__nexusTurnPoll = null; }
                if (window.__nexusTurnStableTimer) { clearTimeout(window.__nexusTurnStableTimer); window.__nexusTurnStableTimer = null; }
                if (window.__nexusTurnHardTimeout) { clearTimeout(window.__nexusTurnHardTimeout); window.__nexusTurnHardTimeout = null; }
                if (window.__nexusTurnRetryTimer) { clearTimeout(window.__nexusTurnRetryTimer); window.__nexusTurnRetryTimer = null; }
                if (window.__nexusSendWaitTimer) { clearTimeout(window.__nexusSendWaitTimer); window.__nexusSendWaitTimer = null; }
                var roots = [document];
                try {
                  var iframes = document.querySelectorAll('iframe');
                  for (var fi = 0; fi < iframes.length; fi++) {
                    try { if (iframes[fi].contentDocument) roots.push(iframes[fi].contentDocument); } catch (e) {}
                  }
                } catch (e) {}
                var stopSel = 'button[aria-label*="stop" i], button[data-testid*="stop" i], button[title*="stop" i]';
                for (var r = 0; r < roots.length; r++) {
                  var stopBtns = querySelectorAllDeep(stopSel, roots[r]);
                  for (var i = 0; i < stopBtns.length; i++) {
                    if (stopBtns[i] && isVisibleEl(stopBtns[i]) && typeof stopBtns[i].click === 'function') {
                      stopBtns[i].click();
                      break;
                    }
                  }
                }
                return JSON.stringify({ ok: true, message: "Autonome Anfrage gestoppt." });
              } catch (err) {
                return JSON.stringify({ ok: false, message: String(err) });
              }
            })();
        """.trimIndent()
    }

    fun buildResetWebChatScript(): String {
        return """
            (function() {
              try {
                $SHADOW_DOM_HELPERS
                var candidates = querySelectorAllDeep(
                  'button[data-testid*="new" i], a[data-testid*="new" i], button[aria-label*="new chat" i], a[aria-label*="new chat" i], button[aria-label*="neuer chat" i], button[title*="new chat" i], button, a',
                  document
                );
                for (var i = 0; i < candidates.length; i++) {
                  var el = candidates[i];
                  if (!isVisibleEl(el)) continue;
                  var lbl = ((el.innerText || '') + ' ' + (el.getAttribute('aria-label') || '') + ' ' + (el.getAttribute('title') || '') + ' ' + (el.getAttribute('data-testid') || '')).toLowerCase().trim();
                  if (lbl.indexOf('new chat') !== -1 || lbl.indexOf('neuer chat') !== -1 || lbl.indexOf('new-chat') !== -1 || lbl.indexOf('new thread') !== -1) {
                    el.click();
                    return JSON.stringify({ ok: true, message: "new_chat_clicked" });
                  }
                }
                return JSON.stringify({ ok: false, message: "no_button" });
              } catch (err) {
                return JSON.stringify({ ok: false, message: String(err) });
              }
            })();
        """.trimIndent()
    }

    fun parseEvaluateResult(rawJsonResult: String?): WebBridgeResult {
        if (rawJsonResult.isNullOrBlank() || rawJsonResult == "null") {
            return WebBridgeResult(false, "Keine Rückmeldung von der Webseite erhalten.")
        }
        return runCatching {
            val unescaped = if (rawJsonResult.startsWith("\"") && rawJsonResult.endsWith("\"")) {
                stringAdapter.fromJson(rawJsonResult) ?: rawJsonResult
            } else {
                rawJsonResult
            }
            val parsed = payloadAdapter.fromJson(unescaped)
                ?: return WebBridgeResult(false, "Antwort konnte nicht verarbeitet werden.")
            WebBridgeResult(
                ok = parsed.ok,
                message = parsed.message.ifBlank { "Abgeschlossen" },
                extractedText = parsed.text
            )
        }.getOrElse {
            WebBridgeResult(false, "Antwort konnte nicht verarbeitet werden.")
        }
    }
}
