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
