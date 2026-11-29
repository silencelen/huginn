'use strict';
// The "Huginn server storage" push: when a NEW cleanup report shows the disk at
// or over notifyPercent, or at least notifyReclaimableBytes that can be freed,
// say so - at most once per 24 h.
//
// Pure: the daemon hands it the report, the settings, the persisted state and
// the clock. The state is { lastScannedAt, lastAt }: lastScannedAt makes a report
// judged once (a delete rewrites report.json with the same scannedAt, and a
// restarted daemon reads the same report again - neither is a new report);
// lastAt is the last push that reached a device, the 24 h window's start.

const { human } = require('./cleanup');

const WINDOW_MS = 24 * 60 * 60 * 1000;

/** The push's text. */
function noticeText(report) {
  const d = (report && report.disk) || {};
  const pct = Number.isFinite(d.percent) ? Math.round(d.percent) : null;
  const free = Number(report && report.reclaimableBytes) || 0;
  const head = pct === null ? '' : `Disk ${pct}% full. `;
  return free > 0
    ? `${head}${human(free)} can be freed — open Server storage to choose.`
    : `${head}Open Server storage to see what fills it.`;
}

/**
 * → `{judge, push, text}`: judge = this report has not been judged before (the
 * caller records its scannedAt); push = send now.
 */
function decide({ report, settings, state, now }) {
  const st = state || {};
  if (!report || !Number.isFinite(report.scannedAt)) return { judge: false, push: false, text: null };
  if (st.lastScannedAt === report.scannedAt) return { judge: false, push: false, text: null };
  const pct = Number(report.disk && report.disk.percent) || 0;
  const free = Number(report.reclaimableBytes) || 0;
  const over = pct >= settings.notifyPercent || free >= settings.notifyReclaimableBytes;
  const quiet = Number.isFinite(st.lastAt) && now - st.lastAt < WINDOW_MS;
  return { judge: true, push: over && !quiet, text: over ? noticeText(report) : null };
}

module.exports = { decide, noticeText, WINDOW_MS };
