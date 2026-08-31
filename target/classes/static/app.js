const presets = {
  tech: { city: "北京", province: "北京", age: 25, gender: "M", device: "MOBILE", os: "Android", keywords: "科技,手机,数码" },
  shop: { city: "广州", province: "广东", age: 32, gender: "F", device: "MOBILE", os: "iOS", keywords: "购物,优惠,折扣" },
  luxury: { city: "上海", province: "上海", age: 38, gender: "M", device: "DESKTOP", os: "Windows", keywords: "高端,腕表,品质" }
};

const $ = (selector) => document.querySelector(selector);
const number = new Intl.NumberFormat("zh-CN");
let currentResponse = null;

document.querySelectorAll("[data-preset]").forEach(button => {
  button.addEventListener("click", () => {
    document.querySelectorAll("[data-preset]").forEach(item => item.classList.remove("active"));
    button.classList.add("active");
    const value = presets[button.dataset.preset];
    Object.entries(value).forEach(([key, fieldValue]) => $(`#${key}`).value = fieldValue);
  });
});

$("#target-form").addEventListener("submit", async event => {
  event.preventDefault();
  const button = $("#run-button");
  button.disabled = true;
  button.firstElementChild.textContent = "正在计算…";
  $("#request-status").textContent = "RUNNING";

  const body = {
    userProfile: {
      userId: `dashboard-${Date.now()}`,
      location: { city: $("#city").value.trim(), province: $("#province").value.trim(), country: "中国" },
      age: Number($("#age").value),
      gender: $("#gender").value,
      device: $("#device").value,
      os: $("#os").value,
      pageKeywords: $("#keywords").value.split(/[,，]/).map(word => word.trim()).filter(Boolean)
    },
    pageUrl: "https://dashboard.local/experiment",
    slotId: "dashboard-main",
    maxAds: Number($("#maxAds").value)
  };

  try {
    const response = await fetch("/api/v1/ad/target", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body)
    });
    if (!response.ok) throw new Error(await readError(response));
    currentResponse = await response.json();
    renderResponse(currentResponse);
    await loadSummary();
  } catch (error) {
    $("#request-status").textContent = "ERROR";
    showToast(error.message || "请求失败，请确认 Redis 与服务已经启动");
  } finally {
    button.disabled = false;
    button.firstElementChild.textContent = "运行定向实验";
  }
});

async function loadSummary() {
  try {
    const response = await fetch("/api/v1/ad/dashboard/summary");
    if (!response.ok) return;
    const data = await response.json();
    $("#metric-active").textContent = number.format(data.activeAds);
    $("#metric-total").textContent = `共 ${data.totalAds} 条广告`;
    $("#metric-views").textContent = number.format(data.views);
    $("#metric-clicks").textContent = number.format(data.clicks);
    $("#metric-actions").textContent = number.format(data.actions);
    $("#metric-ctr").textContent = `CTR ${percent(data.ctr)}`;
    $("#metric-cvr").textContent = `CVR ${percent(data.conversionRate)}`;
    renderIdleDashboard(data.ads || [], data.billingDistribution || {});
  } catch (_) {
    $("#metric-total").textContent = "服务暂未连接";
  }
}

function renderIdleDashboard(ads, billingDistribution) {
  if (!ads.length || !$("#idle-chart")) return;
  const sorted = [...ads].sort((a, b) => Number(b.baseEcpm) - Number(a.baseEcpm));
  const max = Math.max(...sorted.map(ad => Number(ad.baseEcpm) || 0), 1);
  $("#idle-chart").innerHTML = sorted.map((ad, index) => `
    <div class="idle-bar-row">
      <span title="${escapeHtml(ad.title)}">${escapeHtml(shortTitle(ad.title))}</span>
      <div><i style="width:${Math.max(2, Number(ad.baseEcpm) / max * 100)}%;${index === 0 ? "background:var(--lime)" : ""}"></i></div>
      <strong>${Number(ad.baseEcpm).toFixed(2)}</strong>
    </div>`).join("");

  const counts = Object.keys(billingDistribution).length
    ? billingDistribution
    : ads.reduce((result, ad) => {
        result[ad.billingType] = (result[ad.billingType] || 0) + 1;
        return result;
      }, {});
  const total = Math.max(1, Object.values(counts).reduce((sum, value) => sum + Number(value), 0));
  $("#billing-caption").textContent = `CPM ${counts.CPM || 0} · CPC ${counts.CPC || 0} · CPA ${counts.CPA || 0}`;
  $("#billing-bar").innerHTML = ["CPM", "CPC", "CPA"].map(type =>
    `<i class="${type.toLowerCase()}" style="width:${(counts[type] || 0) / total * 100}%"></i>`
  ).join("");
}

function renderResponse(data) {
  $("#empty-state").hidden = true;
  $("#result-content").hidden = false;
  $("#request-status").textContent = data.matchedAds.length ? "MATCHED" : "NO MATCH";
  $("#elapsed").textContent = `${data.elapsedTimeMs} ms`;
  $("#candidate-count").textContent = `${data.totalCandidates} CANDIDATES`;
  renderPipeline(data.pipelineStages || []);
  renderRanking(data.matchedAds || []);
  const predicateStage = (data.pipelineStages || []).find(stage => stage.key === "PREDICATE_FILTER");
  renderTruthTable(data.candidateEvaluations || [], data.candidateEvaluationsTotal || data.totalCandidates, data.candidateEvaluationsTruncated, predicateStage);
}

function renderPipeline(stages) {
  $("#pipeline").innerHTML = stages.map(stage => `
    <article class="stage">
      <div class="stage-label"><span>${escapeHtml(stage.label)}</span><span>${stage.elapsedTimeMs}ms</span></div>
      <strong>${stage.inputCount}<small> → </small>${stage.outputCount}</strong>
      <p title="${escapeHtml(stage.detail || "")}">${escapeHtml(stage.detail || "—")}</p>
    </article>`).join("");
}

function renderRanking(ads) {
  if (!ads.length) {
    $("#ranking").innerHTML = '<div class="no-results">本次没有广告通过全部条件。尝试切换画像或关键词。</div>';
    return;
  }
  const maxScore = Math.max(...ads.map(ad => ad.finalEcpm), 1);
  $("#ranking").innerHTML = ads.map((ad, index) => `
    <article class="ad-row">
      <span class="rank">#${String(index + 1).padStart(2, "0")}</span>
      <div class="ad-title"><strong>${escapeHtml(ad.title)}</strong><span>${escapeHtml(ad.billingType)} · ${escapeHtml((ad.matchedKeywords || []).join(" / ") || "无关键词加成")}</span></div>
      <div class="score-track"><div class="score-bar"><i style="width:${Math.max(3, ad.finalEcpm / maxScore * 100)}%"></i></div><span class="score-label">基础 ${money(ad.baseEcpm)} + 加成 ${money(ad.additionValue)}</span></div>
      <div class="score"><strong>${money(ad.finalEcpm)}</strong><small>FINAL eCPM</small></div>
      <div class="row-actions">
        <button type="button" data-event="click" data-ad-id="${escapeHtml(ad.adId)}">+ 点击</button>
        <button type="button" data-event="action" data-ad-id="${escapeHtml(ad.adId)}">+ 转化</button>
      </div>
    </article>`).join("");

  $("#ranking").querySelectorAll("[data-event]").forEach(button => {
    button.addEventListener("click", () => recordEvent(button));
  });
}

function renderTruthTable(evaluations, total, truncated, predicateStage) {
  $("#evaluation-count").textContent = truncated
    ? `SHOWING ${evaluations.length} / ${total}`
    : `${total || evaluations.length} EVALUATIONS`;
  if (!evaluations.length) {
    $("#predicate-heatmap").innerHTML = '<div class="no-results">没有可用于绘图的谓词判定数据。</div>';
    $("#dimension-chart").innerHTML = "";
    $("#truth-table").innerHTML = '<div class="no-results">没有进入谓词判定阶段的候选广告。</div>';
    return;
  }
  renderPredicateCharts(evaluations, predicateStage);
  const rows = evaluations.map(item => {
    const dimensions = item.dimensions || [];
    const dots = dimensions.map(dim => `<span class="${dim.matched ? "matched" : "failed"}" title="${escapeHtml(dim.label)}：${escapeHtml(dim.operator)} ${escapeHtml(dim.expectedValue)}">${dim.dimension.slice(0, 1)}</span>`).join("");
    return `<tr>
      <td><strong>${escapeHtml(item.adId)}</strong><br><span>${escapeHtml(item.title)}</span></td>
      <td class="${item.matched ? "yes" : "no"}">${item.matched ? "通过" : "拦截"}</td>
      <td><div class="dimension-dots">${dots || "—"}</div></td>
      <td class="mask">${binary(item.matchedMask)} / ${binary(item.requiredMask)}</td>
      <td>${percent(item.matchRate)}</td>
    </tr>`;
  }).join("");
  $("#truth-table").innerHTML = `<table>
    <thead><tr><th>候选广告</th><th>结论</th><th>维度命题</th><th>匹配 / 需求掩码</th><th>匹配率</th></tr></thead>
    <tbody>${rows}</tbody>
  </table>`;
}

function renderPredicateCharts(evaluations, predicateStage) {
  const fullInput = Number(predicateStage?.inputCount ?? evaluations.length);
  const passed = Number(predicateStage?.outputCount ?? evaluations.filter(item => item.matched).length);
  const rejected = Math.max(0, fullInput - passed);
  const passRate = fullInput ? passed / fullInput : 0;
  const averageRate = evaluations.reduce((sum, item) => sum + Number(item.matchRate || 0), 0) / evaluations.length;
  const donut = $("#predicate-donut");
  donut.style.setProperty("--pass-angle", `${passRate * 360}deg`);
  donut.querySelector("strong").textContent = percent(passRate);
  $("#predicate-passed").textContent = number.format(passed);
  $("#predicate-rejected").textContent = number.format(rejected);
  $("#predicate-average").textContent = percent(averageRate);

  const dimensions = new Map();
  evaluations.forEach(item => (item.dimensions || []).forEach(dim => {
    const stat = dimensions.get(dim.dimension) || { label: dim.label || dim.dimension, passed: 0, total: 0 };
    stat.total += 1;
    if (dim.matched) stat.passed += 1;
    dimensions.set(dim.dimension, stat);
  }));

  $("#dimension-chart").innerHTML = [...dimensions.values()]
    .sort((a, b) => (b.passed / b.total) - (a.passed / a.total))
    .map(stat => {
      const rate = stat.total ? stat.passed / stat.total : 0;
      return `<div class="dimension-row"><span>${escapeHtml(stat.label)}</span><div class="dimension-track"><i style="width:${rate * 100}%"></i></div><strong>${percent(rate)}</strong></div>`;
    }).join("");

  const dimensionKeys = [...dimensions.keys()];
  const dimensionLabels = dimensionKeys.map(key => dimensions.get(key).label);
  const displayed = evaluations.slice(0, 16);
  const columns = `92px repeat(${Math.max(1, dimensionKeys.length)}, minmax(54px, 1fr))`;
  const header = `<span></span>${dimensionLabels.map(label => `<span class="heat-column">${escapeHtml(label)}</span>`).join("")}`;
  const rows = displayed.map(item => {
    const resultMap = new Map((item.dimensions || []).map(dim => [dim.dimension, dim.matched]));
    const cells = dimensionKeys.map(key => {
      if (!resultMap.has(key)) return '<span class="heat-cell na">—</span>';
      return resultMap.get(key) ? '<span class="heat-cell yes">✓</span>' : '<span class="heat-cell no">×</span>';
    }).join("");
    return `<span class="heat-label" title="${escapeHtml(item.title)}">${escapeHtml(item.adId)}</span>${cells}`;
  }).join("");
  $("#predicate-heatmap").innerHTML = `<div class="heatmap-grid" style="grid-template-columns:${columns}">${header}${rows}</div>`;
}

async function recordEvent(button) {
  if (!currentResponse) return;
  const isAction = button.dataset.event === "action";
  button.disabled = true;
  try {
    const query = new URLSearchParams({ adId: button.dataset.adId, isAction: String(isAction) });
    const response = await fetch(`/api/v1/ad/click/${encodeURIComponent(currentResponse.targetingId)}?${query}`, { method: "POST" });
    if (!response.ok) throw new Error(await readError(response));
    showToast(isAction ? "转化事件已记录，CPA 权重将更新" : "点击事件已记录，CTR 将实时更新");
    await loadSummary();
  } catch (error) {
    showToast(error.message || "事件记录失败");
  } finally {
    button.disabled = false;
  }
}

async function readError(response) {
  try {
    const body = await response.json();
    return body.detail || body.message || `请求失败 (${response.status})`;
  } catch (_) {
    return `请求失败 (${response.status})`;
  }
}

function percent(value) { return `${((Number(value) || 0) * 100).toFixed(2)}%`; }
function money(value) { return `¥${(Number(value) || 0).toFixed(2)}`; }
function binary(value) { return (Number(value) >>> 0).toString(2).padStart(8, "0").slice(-8); }
function shortTitle(value) { return String(value || "—").replace(/发布|限时|鉴赏|入门/g, "").slice(0, 6); }
function escapeHtml(value) {
  return String(value ?? "").replace(/[&<>'"]/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "'": "&#39;", '"': "&quot;" })[char]);
}

let toastTimer;
function showToast(message) {
  const toast = $("#toast");
  toast.textContent = message;
  toast.classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => toast.classList.remove("show"), 2800);
}

loadSummary();

$("#focus-form").addEventListener("click", () => {
  $("#city").focus();
  $("#target-form").scrollIntoView({ behavior: "smooth", block: "center" });
});
