package com.example.gapnotifier

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class SoapTemplate(
    val id: String,
    val name: String,
    val subjective: String,
    val objective: String,
    val assessment: String,
    val plan: String,
    val functionalGoal: String
) {
    fun filledBadges(): String {
        val parts = mutableListOf<String>()
        if (subjective.isNotBlank()) parts.add("S")
        if (objective.isNotBlank()) parts.add("O")
        if (assessment.isNotBlank()) parts.add("A")
        if (plan.isNotBlank()) parts.add("P")
        if (functionalGoal.isNotBlank()) parts.add("Goal")
        return if (parts.isEmpty()) "Empty" else parts.joinToString(" · ")
    }
}

object SoapTemplates {
    private const val KEY = "soap_templates"

    private fun defaults(): List<SoapTemplate> = listOf(
        SoapTemplate(
            id = "default-followup",
            name = "Standard Follow-up",
            subjective = "Client reports ",
            objective = "Posture/ROM: \nPalpation: ",
            assessment = "Treatment performed: ",
            plan = "Home care: \nFollow-up in ",
            functionalGoal = "Improve mobility and reduce discomfort during daily activities."
        ),
        SoapTemplate(
            id = "default-initial",
            name = "Initial Assessment",
            subjective = "Chief complaint: \nOnset/Duration: \nAggravating/Relieving factors: ",
            objective = "Observation: \nActive/Passive ROM: \nPalpation/Special tests: ",
            assessment = "Clinical impression & treatment provided: ",
            plan = "Treatment plan: \nHome exercises/stretches: \nRe-evaluation: ",
            functionalGoal = "Restore pain-free function for "
        )
    )

    fun load(sp: SharedPreferences): MutableList<SoapTemplate> {
        if (!sp.contains(KEY)) {
            val defs = defaults().toMutableList()
            save(sp, defs)
            return defs
        }
        val raw = sp.getString(KEY, "[]") ?: "[]"
        val out = mutableListOf<SoapTemplate>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    SoapTemplate(
                        id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                        name = o.optString("name", "Untitled"),
                        subjective = o.optString("subjective", ""),
                        objective = o.optString("objective", ""),
                        assessment = o.optString("assessment", ""),
                        plan = o.optString("plan", ""),
                        functionalGoal = o.optString("functionalGoal", "")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun save(sp: SharedPreferences, list: List<SoapTemplate>) {
        val arr = JSONArray()
        for (t in list) {
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("name", t.name)
                    .put("subjective", t.subjective)
                    .put("objective", t.objective)
                    .put("assessment", t.assessment)
                    .put("plan", t.plan)
                    .put("functionalGoal", t.functionalGoal)
            )
        }
        sp.edit().putString(KEY, arr.toString()).apply()
    }

    fun upsert(sp: SharedPreferences, tpl: SoapTemplate): MutableList<SoapTemplate> {
        val list = load(sp)
        val idx = list.indexOfFirst { it.id == tpl.id }
        if (idx >= 0) list[idx] = tpl else list.add(tpl)
        save(sp, list)
        return list
    }

    fun delete(sp: SharedPreferences, id: String): MutableList<SoapTemplate> {
        val list = load(sp)
        list.removeAll { it.id == id }
        save(sp, list)
        return list
    }

    fun formatPlainText(tpl: SoapTemplate): String {
        val sections = listOf(
            "Subjective" to tpl.subjective,
            "Objective" to tpl.objective,
            "Assessment / Action" to tpl.assessment,
            "Plan" to tpl.plan,
            "Functional Goal" to tpl.functionalGoal
        ).filter { it.second.isNotBlank() }
        return sections.joinToString("\n\n") { (label, value) -> "$label:\n$value" }
    }

    fun copyToClipboard(ctx: Context, tpl: SoapTemplate) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(tpl.name, formatPlainText(tpl)))
    }

    /**
     * Builds JavaScript to inject a SOAP template into TeleHippo's 6-field SOAP note form
     * (Subjective, Objective/Objection, Assessment/Action, Plan, [Functional Limitation skipped], Functional Goal).
     * Returns a JSON string: {"filled":["Subjective",...],"totalEditors":N}
     */
    fun buildFillScript(tpl: SoapTemplate, append: Boolean): String {
        val payload = JSONObject()
            .put("subjective", tpl.subjective)
            .put("objective", tpl.objective)
            .put("assessment", tpl.assessment)
            .put("plan", tpl.plan)
            .put("functionalGoal", tpl.functionalGoal)
            .toString()
        val appendLit = if (append) "true" else "false"
        return """
            (function(){
              try {
                var data = $payload;
                var append = $appendLit;

                function norm(s) {
                  return (s || '').toLowerCase().replace(/\s+/g, ' ').trim();
                }

                function isVisible(el) {
                  if (!el) return false;
                  var win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
                  var st = win.getComputedStyle(el);
                  if (!st || st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                  var r = el.getBoundingClientRect();
                  return r.width > 10 && r.height > 10;
                }

                function collectDocs(doc, out) {
                  out.push(doc);
                  var frames = doc.querySelectorAll('iframe');
                  for (var i = 0; i < frames.length; i++) {
                    try {
                      if (frames[i].contentDocument) collectDocs(frames[i].contentDocument, out);
                    } catch (e) {}
                  }
                }

                function collectEditors(root) {
                  var raw = Array.prototype.slice.call(
                    root.querySelectorAll('textarea:not([disabled]):not([readonly]), [contenteditable="true"], .ql-editor, [role="textbox"]')
                  );
                  var visible = raw.filter(isVisible);
                  return visible.filter(function(el) {
                    return !visible.some(function(other) {
                      return other !== el && el.contains(other);
                    });
                  });
                }

                function pickEditors() {
                  var docs = [];
                  collectDocs(document, docs);
                  var bestSoapModal = null;
                  var bestSoapEditors = [];
                  var largestModalEditors = [];
                  for (var d = 0; d < docs.length; d++) {
                    var modals = Array.prototype.slice.call(
                      docs[d].querySelectorAll('.ant-modal-content, .ant-drawer-content, [role="dialog"]')
                    ).filter(isVisible);
                    for (var i = 0; i < modals.length; i++) {
                      var eds = collectEditors(modals[i]);
                      if (!eds.length) continue;
                      var txt = norm(modals[i].innerText || modals[i].textContent);
                      if (txt.indexOf('subjective') >= 0 || txt.indexOf('soap') >= 0) {
                        if (eds.length >= bestSoapEditors.length) {
                          bestSoapModal = modals[i];
                          bestSoapEditors = eds;
                        }
                      }
                      if (eds.length >= largestModalEditors.length) {
                        largestModalEditors = eds;
                      }
                    }
                  }
                  if (bestSoapEditors.length > 0) return { root: bestSoapModal, editors: bestSoapEditors };
                  if (largestModalEditors.length > 0) return { root: document, editors: largestModalEditors };
                  var all = [];
                  for (var d2 = 0; d2 < docs.length; d2++) {
                    all = all.concat(collectEditors(docs[d2]));
                  }
                  return { root: document, editors: all };
                }

                function getLabelText(el) {
                  var doc = el.ownerDocument || document;
                  var parts = [];
                  ['aria-label', 'placeholder', 'data-placeholder', 'name', 'id'].forEach(function(a) {
                    var v = el.getAttribute(a);
                    if (v) parts.push(v);
                  });
                  if (el.id) {
                    try {
                      var lbl = doc.querySelector('label[for="' + CSS.escape(el.id) + '"]');
                      if (lbl && lbl.innerText) parts.push(lbl.innerText);
                    } catch (e) {}
                  }
                  var formItem = el.closest ? el.closest('.ant-form-item, .form-group, .field') : null;
                  if (formItem) {
                    var fl = formItem.querySelector('.ant-form-item-label, label, h1, h2, h3, h4, h5, h6, strong');
                    if (fl && !fl.contains(el) && fl.innerText) parts.push(fl.innerText);
                  }
                  var cur = el;
                  for (var depth = 0; depth < 6 && cur && cur.parentElement; depth++) {
                    var prev = cur.previousElementSibling;
                    while (prev && !norm(prev.innerText || prev.textContent)) {
                      prev = prev.previousElementSibling;
                    }
                    if (prev && !prev.contains(el) && !prev.querySelector('textarea, [contenteditable="true"], .ql-editor')) {
                      var pt = norm(prev.innerText || prev.textContent);
                      if (pt && pt.length <= 160) {
                        parts.push(pt);
                        break;
                      }
                    }
                    cur = cur.parentElement;
                  }
                  return norm(parts.join(' | '));
                }

                function readVal(el) {
                  if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') return el.value || '';
                  return (el.innerText || el.textContent || '').replace(/\u200B/g, '');
                }

                function writeVal(el, val) {
                  var win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
                  var existing = readVal(el).trim();
                  var finalVal = (append && existing) ? (existing + '\n' + val) : val;
                  if (el.tagName === 'TEXTAREA' || el.tagName === 'INPUT') {
                    var proto = el.tagName === 'TEXTAREA' ? win.HTMLTextAreaElement.prototype : win.HTMLInputElement.prototype;
                    var desc = Object.getOwnPropertyDescriptor(proto, 'value');
                    if (desc && desc.set) {
                      desc.set.call(el, finalVal);
                    } else {
                      el.value = finalVal;
                    }
                    el.dispatchEvent(new win.Event('input', { bubbles: true }));
                    el.dispatchEvent(new win.Event('change', { bubbles: true }));
                  } else {
                    el.focus();
                    try {
                      var doc = el.ownerDocument || document;
                      var sel = win.getSelection();
                      var range = doc.createRange();
                      range.selectNodeContents(el);
                      sel.removeAllRanges();
                      sel.addRange(range);
                      var ok = doc.execCommand('insertText', false, finalVal);
                      if (!ok) el.innerText = finalVal;
                    } catch (e) {
                      el.innerText = finalVal;
                    }
                    el.dispatchEvent(new win.Event('input', { bubbles: true }));
                    el.dispatchEvent(new win.Event('change', { bubbles: true }));
                  }
                }

                var picked = pickEditors();
                var root = picked.root;
                var editors = picked.editors;
                var specs = [
                  { key: 'subjective', label: 'Subjective', re: /\bsubjective\b/i, pos: 0 },
                  { key: 'objective', label: 'Objective', re: /\bobjecti(ve|on)\b/i, pos: 1 },
                  { key: 'assessment', label: 'Assessment', re: /\b(assessment|action)\b/i, pos: 2 },
                  { key: 'plan', label: 'Plan', re: /\bplan\b/i, pos: 3 },
                  { key: 'functionalGoal', label: 'Functional Goal', re: /functional\s*goals?\b/i, pos: 5 }
                ];

                var used = [];
                var matched = {};
                var labels = editors.map(getLabelText);

                // Pass 1: match by label text
                specs.forEach(function(sp) {
                  for (var i = 0; i < editors.length; i++) {
                    if (used.indexOf(i) >= 0) continue;
                    var lt = labels[i];
                    var isPureLimitation = /\bfunctional\s*limitation/i.test(lt) &&
                      !/\b(subjective|objecti(ve|on)|assessment|action|plan|functional\s*goals?)\b/i.test(lt);
                    if (isPureLimitation) continue;
                    if (sp.re.test(lt)) {
                      matched[sp.key] = editors[i];
                      used.push(i);
                      break;
                    }
                  }
                });

                // Pass 2: positional fallback for TeleHippo's 6-field SOAP layout
                var rootText = norm((root === document ? document.body : root).innerText || '');
                if (editors.length >= 4 && (rootText.indexOf('subjective') >= 0 || rootText.indexOf('soap') >= 0)) {
                  specs.forEach(function(sp) {
                    if (!matched[sp.key] && editors[sp.pos] && used.indexOf(sp.pos) < 0) {
                      matched[sp.key] = editors[sp.pos];
                      used.push(sp.pos);
                    }
                  });
                }

                var filled = [];
                specs.forEach(function(sp) {
                  var val = (data[sp.key] || '').trim();
                  if (!val) return;
                  var el = matched[sp.key];
                  if (el) {
                    writeVal(el, data[sp.key]);
                    filled.push(sp.label);
                  }
                });

                return JSON.stringify({ filled: filled, totalEditors: editors.length });
              } catch (err) {
                return JSON.stringify({ filled: [], totalEditors: 0, error: String(err) });
              }
            })();
        """.trimIndent()
    }
}
