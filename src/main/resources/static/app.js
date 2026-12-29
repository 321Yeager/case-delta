'use strict';

const $ = selector => document.querySelector(selector);
const main = $('#main');
const dialog = $('#dialog');
const label = { reuse:'复用', revise:'修订', add:'新增', A:'仅修订', B:'规则补充', C:'模型补充' };
const changeTitle = { maximum:'上限降低', required:'改为必填', enum:'枚举变化' };
const pages = { analysis:'变更分析', review:'用例审核', history:'实验记录' };
let overview;
let analysis;
let report;
let operationIndex = 0;
let historySource = 'all';
let mode = 'B';
let filter = 'all';
let tab = 'analysis';
let edits = new Map();
let pending;
let noticeTimeout;

function escapeHtml(value) {
  return String(value ?? '').replace(/[&<>"']/g, chr => ({
    '&':'&amp;', '<':'&lt;', '>':'&gt;', '"':'&quot;', "'":'&#39;'
  })[chr]);
}
const esc = escapeHtml;
const verb = method => `<span class="verb ${method === 'POST' ? 'post' : ''}">${esc(method)}</span>`;
const tag = action => `<span class="tag ${action}">${label[action]}</span>`;
const code = value => `<code>${esc(value)}</code>`;
const status = value => `<span class="status ${value === 200 ? '' : 'error'}">${value || '异常'}</span>`;
const showDate = time => new Date(time).toLocaleString('zh-CN', {hour12:false});
const newId = () => crypto.randomUUID();
const inputOf = request => request.query ?? request.body;
const sameOperation = (request, op) => op.method === request.method && op.path === request.path;
const changesFor = op => analysis.changes.filter(change => sameOperation(change, op));
const count = (rows, action) => rows.filter(row => row.action === action).length;
const ratio = (part, base) => base ? `${Number((100 * part / base).toFixed(1))}%` : '—';
const option = (value, name, selected) => `<option value="${esc(value)}" ${selected === value ? 'selected' : ''}>${esc(name)}</option>`;

function notify(message, duration = 4200) {
  clearTimeout(noticeTimeout);
  $('#notice').textContent = message;
  $('#notice').hidden = false;
  noticeTimeout = setTimeout(() => { $('#notice').hidden = true; }, duration);
}

async function api(path, body) {
  const options = body === undefined ? {} : {
    method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify(body)
  };
  const response = await fetch('/api' + path, options);
  const result = await response.json();
  if (!response.ok || result.code !== 200) throw new Error(result.message || '请求失败，请重试。');
  return result.data;
}

async function refresh() {
  overview = await api('/overview');
  $('#model').innerHTML = `<i class="dot ${overview.ready ? 'ready' : ''}"></i>${overview.ready ? esc(overview.model) : '模型未配置'}`;
}

async function guarded(task) {
  if (document.body.classList.contains('busy')) return;
  document.body.classList.add('busy');
  main.setAttribute('aria-busy','true');
  try {
    await task();
  } catch (error) {
    if (dialog.open) {
      $('#error').textContent = error.message;
    } else {
      notify(error.message, 7000);
    }
  } finally {
    document.body.classList.remove('busy');
    main.removeAttribute('aria-busy');
  }
}

function download(name, object) {
  const blob = new Blob([JSON.stringify(object, null, 2)], {type:'application/json;charset=utf-8'});
  const link = document.createElement('a');
  link.href = URL.createObjectURL(blob);
  link.download = name + '.json';
  document.body.append(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(link.href), 15000);
}

function showDialog(title, content) {
  dialog.innerHTML = `<div class="spread"><h2 id="dialog-title">${esc(title)}</h2>
    <button class="close" data-act="close" aria-label="关闭">×</button></div>${content}
    <p id="error" class="error" role="alert"></p>`;
  dialog.showModal();
}

function showImport() {
  showDialog('导入接口版本', `<p>选择两份 OpenAPI 3.0 JSON 和旧用例数组。支持 GET 查询参数及 POST 单层 JSON 请求体，接口需约定 200 和 400 响应。</p>
    <form id="upload">
      <label>旧版本接口文档<input name="v1" type="file" accept=".json" required></label>
      <label>新版本接口文档<input name="v2" type="file" accept=".json" required></label>
      <label>历史测试用例<input name="cases" type="file" accept=".json" required></label>
      <p class="muted">自定义文档可分析、生成并导出。自动执行与评分仅对内置样本开放。</p>
      <div class="actions"><button type="button" data-act="close">取消</button><button class="main">导入并分析</button></div>
    </form>`);
}

async function importFiles(form) {
  const bundle = {};
  for (const [field,file] of new FormData(form)) {
    if (file.size > 2000000) throw new Error('请将单个文件控制在 2 MB 以内。');
    try {
      bundle[field] = JSON.parse(await file.text());
    } catch {
      throw new Error(file.name + ' 的 JSON 格式有误。');
    }
  }
  const result = await api('/sources', bundle);
  await refresh();
  dialog.close();
  localStorage.setItem('case-delta-source', result.sourceId);
  selectAnalysis(result);
  notify('导入成功，已完成版本对比。');
}

function showModel() {
  showDialog('模型连接', `<p>${overview.ready ? '当前已配置 ' + esc(overview.model) + '。运行 C 组时将发送变更字段、相关约束和旧请求中的已测值。' : 'A、B 两组可直接在本地运行。C 组使用兼容 Chat Completions 的模型接口。'}</p>
    <p>在启动环境设置以下变量后重启服务。</p>
    <pre>CASE_LLM_URL     完整的 /chat/completions 地址
CASE_LLM_MODEL   服务端模型标识
CASE_LLM_KEY     服务要求的密钥</pre>
    <p class="muted">可使用本机 HTTP 或远端 HTTPS 接口。只在后端读取密钥。评测答案与其他接口的数据不会发送给模型。</p>
    <div class="actions"><button data-act="close" class="main">关闭</button></div>`);
}

function sources(selected) {
  return overview.sources.map(item => option(item.id, item.id === 'dev' || item.id === 'eval'
    ? '校园图书馆系统 · ' + item.title : item.title + ' · ' + item.id.slice(0,5), selected)).join('');
}

function selectAnalysis(result) {
  analysis = result;
  operationIndex = 0;
  pending = null;
  filter = 'all';
  renderAnalysis();
}

function renderAnalysis() {
  const changed = analysis.operations.filter(op => changesFor(op).length).length;
  const rows = analysis.proposals;
  main.innerHTML = `<div class="toolbar">
    <h1>接口变更分析</h1>
    <div class="actions">
      <button data-act="import">导入文件</button>
        <button data-act="run-mode" data-mode="A">A · 仅修订</button>
        <button data-act="run-mode" data-mode="B">B · 规则补充</button>
        <button data-act="run-mode" data-mode="C" class="main"><span class="play"></span>C · 调用模型</button>
    </div></div>
    <div class="panel summary">
      <select id="source" aria-label="样本组">${sources(analysis.sourceId)}</select>
      <div class="version">v${esc(analysis.oldVersion)}<span>→</span>v${esc(analysis.newVersion)}</div>
      <div class="stats">
        <div><small>变更接口</small><b>${changed}<em> / ${analysis.operations.length}</em></b></div>
        <div><small>原样复用</small><b>${count(rows,'reuse')}</b></div>
        <div><small>需修订</small><b style="color:var(--old)">${count(rows,'revise')}</b></div>
      </div>
    </div>
    ${analysis.executable ? '' : '<div class="callout">自定义接口仅做静态分析，候选结果需在你的测试环境中验证。</div>'}
    <div class="workspace">
      <aside class="panel side"><div class="spread"><h2>接口列表</h2><small>${analysis.operations.length} 个</small></div>
        <div class="side-list">${analysis.operations.map(routeButton).join('')}</div>
        <div class="files"><button data-act="files" class="text">查看源文件 ↗</button></div>
      </aside>
      <section class="panel detail" id="detail"></section>
    </div>`;
  renderDetail();
}

function routeButton(op,index) {
  const changes = changesFor(op);
  const text = changes.length > 1 ? changes.length + ' 处变更' : (changes.length ? changeTitle[changes[0].rule] : '无变更');
  return `<button class="route" data-act="route" data-index="${index}">
    <span class="hstack">${verb(op.method)}${code(op.path)}</span>
    <span class="spread"><small>${esc(op.title)}</small><span class="tag ${changes.length ? '' : 'reuse'}">${text}</span></span></button>`;
}

function renderDiff(op, change) {
  const field = op.fields[change.field];
  const location = op.method === 'GET' ? 'query' : 'body';
  function half(old) {
    const values = { type:field.type };
    if (field.minimum != null) values.minimum = field.minimum;
    if (field.minLength != null) values.minLength = field.minLength;
    values[change.rule] = old ? change.before : change.after;
    const lines = Object.entries(values).map(([name,value],index) => {
      const marked = name === change.rule;
      return `<div class="code-line ${marked ? (old ? 'minus' : 'plus') : ''}"><span class="num">${marked ? (old ? '−' : '+') : index + 1}</span><span>${name}: <span class="value">${esc(JSON.stringify(value))}</span></span></div>`;
    }).join('');
    return `<div class="half"><div class="diff-title">${old ? '旧版本' : '新版本'}<code>v${esc(old ? analysis.oldVersion : analysis.newVersion)}</code></div>
      <div class="code-block">${lines}</div></div>`;
  }
  return `<div class="diff">${half(true)}${half(false)}</div><div class="change-info">${code(location + '.' + change.field)}　${changeTitle[change.rule]}　${code(JSON.stringify(change.before))}<span class="arrow">→</span>${code(JSON.stringify(change.after))}</div>`;
}

function renderDetail() {
  document.querySelectorAll('.route').forEach((button,index) => {
    button.classList.toggle('active',index === operationIndex);
    button.setAttribute('aria-pressed',index === operationIndex);
  });
  const op = analysis.operations[operationIndex];
  const changes = changesFor(op);
  const rows = analysis.proposals.filter(row => sameOperation(row.request,op));
  $('#detail').innerHTML = `<div class="padded">
    <div class="spread detail-heading">
      <div class="hstack wrap"><h2>${esc(op.title)}</h2>${verb(op.method)}${code(op.path)}</div>
      <small class="nowrap">${changes.length} 处变更</small>
    </div>
    ${changes.length ? changes.map(change => renderDiff(op, change)).join('') : '<p class="callout">字段规则相同，现有用例可直接复用。</p>'}
    </div>
    <div class="spread table-heading"><h2>历史用例 <small>${rows.length} 条</small></h2>${filterBar(rows)}</div>
    <div class="table-wrap"><table><thead><tr><th>编号</th><th>请求参数</th><th>预期状态码</th><th>建议</th><th>判断依据</th></tr></thead>
    <tbody>${rows.filter(matchFilter).map(row => `<tr class="${row.action === 'revise' ? 'changed' : ''}">
      <td>${code(row.request.caseId)}</td><td>${code(JSON.stringify(inputOf(row.request)))}</td>
      <td class="nowrap">${showChange(row)}</td><td>${tag(row.action)}</td><td class="reason">${esc(row.reason)}</td></tr>`).join('')}</tbody></table>
      ${rows.length ? '' : '<p class="placeholder">这个接口还没有旧用例。</p>'}
    </div>`;
}

function showChange(row) {
  const prior = row.oldStatus !== undefined && row.oldStatus !== row.request.expectedStatus
    ? status(row.oldStatus) + '<span class="arrow">→</span>' : '';
  return prior + status(row.request.expectedStatus);
}

function matchFilter(row) {
  return filter === 'all' || row.action === filter;
}

function filterBar(rows) {
  const buttons = ['all','revise','add','reuse'].filter(key => key === 'all' || count(rows,key));
  return `<div class="chips">${buttons.map(key => `<button data-act="filter" data-key="${key}" class="${key === filter ? 'selected' : ''}">${key === 'all' ? '全部' : label[key] + ' ' + count(rows,key)}</button>`).join('')}</div>`;
}

async function startRun() {
  if (mode === 'C' && analysis.changes.length) {
    if (!overview.ready) {
      showModel();
      return;
    }
    if (!dialog.open) {
      showDialog('运行模型补充', `<p>将向已配置的 ${esc(overview.model)} 发送已变更字段、约束及这些字段的历史取值。执行结果会在本机保存。</p>
        <div class="actions"><button data-act="close">取消</button><button data-act="confirm-model" class="main">开始生成</button></div>`);
      return;
    }
    dialog.close();
  }
    const runButton = document.querySelector('button[data-act="run-mode"][data-mode="' + mode + '"]');
  const original = runButton.innerHTML;
    runButton.textContent = mode === 'C' ? '正在调用模型…' : mode === 'B' ? '正在按规则生成…' : '正在修订…';
  runButton.disabled = true;
  pending ??= {id:newId(),sourceId:analysis.sourceId,mode};
  try {
    const next = await api('/runs', pending);
    pending = null;
    useReport(next);
    location.hash = 'review';
  } finally {
    runButton.innerHTML = original;
    runButton.disabled = false;
  }
}

function useReport(value) {
  report = value;
  const items = report.review?.edits ?? report.run.outcomes.filter(row => row.action !== 'reuse')
    .map(row => ({caseId:row.request.caseId, accepted:true}));
  edits = new Map(items.map(item => [item.caseId, item]));
}

function showMetrics(stats) {
  if (!stats) return '<div class="callout">此轮使用自定义文档，已完成静态校验。请导出用例在对应环境执行。</div>';
  const total = stats.covered.length + stats.missed.length;
  const metrics = [
    ['命中测试点',stats.covered.length,total],
    ['执行通过',stats.passed,stats.executed],
    ['影响识别查准率',stats.truePositive,stats.truePositive + stats.falsePositive.length],
    ['影响识别查全率',stats.truePositive,stats.truePositive + stats.falseNegative.length]
  ];
  return `<section class="panel summary report"><div class="stats">
    ${metrics.map(([name,part,base]) => `<div><small>${name}</small><b>${ratio(part,base)} <em>${part}/${base}</em></b></div>`).join('')}
    </div>
    <div class="points"><small>测试点</small>
      ${[...stats.covered,...stats.missed].sort().map(id => `<span class="tag ${stats.covered.includes(id) ? 'add' : 'reuse'}">${esc(id)}</span>`).join('')}
      <small>${stats.missed.length ? '未命中 ' + esc(stats.missed.join('、')) : '全部命中'}</small>
    </div></section>`;
}

function renderReview() {
  if (!report) {
    main.innerHTML = `<div class="panel placeholder"><h2>暂无待审用例</h2><p>选择一组接口，生成用例后在这里审核。</p>
      <a href="#analysis" class="tag">前往变更分析 →</a></div>`;
    return;
  }
  const {run,review} = report;
  const rows = run.outcomes;
  const {batch,rejected} = run.generation;
  const saved = Boolean(review);
  const heading = saved ? '已审核用例' : '用例审核';
  const accepted = [...edits.values()].filter(item => item.accepted).length;
  main.innerHTML = `<div class="toolbar"><div><h1>${heading}</h1>
    <p class="muted">${esc(run.analysis.title)}　${run.mode} · ${label[run.mode]}　${showDate(run.createdAt)}</p></div>
    <div class="actions"><button data-act="evidence">导出实验记录</button>
    ${saved ? '<button class="main" data-act="export">导出 V2 用例</button>' : '<button class="main" data-act="review">确认审核并导出</button>'}</div></div>
    ${batch.state === 'failed' ? `<p class="callout warning">C 组失败 · ${esc(batch.detail)} 以下指标来自保留的旧用例。</p>` : ''}
    ${showMetrics(run.metrics)}
    <section class="panel"><div class="spread table-heading">
    <h2>${run.metrics ? '自动执行结果' : '静态分析结果'} <small>${rows.length} 条</small></h2>${filterBar(rows)}</div>
    <div class="table-wrap"><table class="review-table"><thead><tr>
    <th>编号</th><th>操作</th><th>接口与请求</th><th>自动预期</th><th>实测</th><th>命中</th><th>处理依据</th><th>审核选择</th>
    </tr></thead><tbody>
    ${rows.map((row,index) => matchFilter(row) ? resultRow(row,index,saved) : '').join('')}
    </tbody></table></div>
    <details><summary>候选记录　${batch.candidates.length} 条原始候选，${rejected.length} 条被拦截</summary>
      <p class="change-info">${esc(batch.detail)}</p>
      ${batch.usage ? `<p class="muted">${esc(batch.model)} · ${(batch.usage.elapsedMillis / 1000).toFixed(2)} 秒
        ${batch.usage.promptTokens >= 0 ? ' · 输入 ' + batch.usage.promptTokens + ' tokens' : ''}
        ${batch.usage.completionTokens >= 0 ? ' · 输出 ' + batch.usage.completionTokens + ' tokens' : ''}</p>` : ''}
      ${rejected.map(item => `<p>第 ${item.position} 条 · ${esc(item.reason)}</p>`).join('')}
      <pre>${esc(batch.raw || JSON.stringify(batch.candidates,null,2))}</pre></details>
    ${batch.prompt ? `<details><summary>实际发送的提示词</summary><pre>${esc(batch.prompt)}</pre></details>` : ''}
    </section>
    <section class="panel spread foot"><div><b id="decisions">${decisionText(accepted)}</b>
      <p class="muted">审核修改只影响导出的用例，表中的自动结果用于实验对照。</p></div>
      <div class="actions">${saved ? `<span class="saved">已保存 · ${review.cases.length} 条</span>` : '<button class="small" data-act="all">全部采纳</button><button class="small" data-act="none">全部驳回</button>'}</div></section>`;
}

function decisionText(accepted) {
  return `复用 ${count(report.run.outcomes,'reuse')} 条，采纳 ${accepted} 条，驳回 ${edits.size - accepted} 条`;
}

function resultRow(row,index,saved) {
  const request = row.request;
  const edit = edits.get(request.caseId);
  let controls = '<small>直接沿用</small>';
  if (edit) {
    controls = saved ? `<small>${edit.accepted ? '已采纳' : '已驳回'}</small>` :
      `<label class="checked"><input type="checkbox" data-edit="${index}" ${edit.accepted ? 'checked' : ''}>采纳</label>`;
    controls += ` <button class="text" data-act="edit" data-index="${index}">${saved ? '查看' : (edit.input ? '已编辑' : '编辑')}</button>`;
  }
  return `<tr><td>${code(request.caseId)}</td><td>${tag(row.action)}</td><td>
    <div class="hstack">${verb(request.method)}${code(request.path)}</div>${code(JSON.stringify(inputOf(request)))}</td>
    <td class="nowrap">${showChange(row)}</td><td>${row.actualStatus == null ? '—' : status(row.actualStatus)}</td>
    <td>${esc(row.points.join('、')) || '—'}</td><td class="reason">${esc(row.reason)}</td><td class="row-action">${controls}</td></tr>`;
}

function showEdit(index) {
  const request = report.run.outcomes[index].request;
  const edit = edits.get(request.caseId);
  const value = edit.input ?? inputOf(request);
  const expected = edit.expectedStatus ?? request.expectedStatus;
  const locked = report.review ? 'disabled' : '';
  showDialog('审核用例 ' + request.caseId, `<p>${verb(request.method)}　${code(request.path)}</p>
    <form id="edit-form" data-index="${index}">
      <label>${request.method === 'GET' ? '查询参数' : '请求体'} JSON<textarea name="input" rows="5" required ${locked}>${esc(JSON.stringify(value,null,2))}</textarea></label>
      <label>预期状态码<select name="status" ${locked}>${[200,400].map(item => option(item,item,expected)).join('')}</select></label>
      ${locked ? '' : '<div class="actions"><button type="button" data-act="close">取消</button><button class="main">应用并采纳</button></div>'}
    </form>`);
}

function applyEdit(form) {
  const request = report.run.outcomes[Number(form.dataset.index)].request;
  const fields = new FormData(form);
  let value;
  try {
    value = JSON.parse(fields.get('input'));
  } catch {
    throw new Error('请检查输入的 JSON 是否完整。');
  }
  if (!value || Array.isArray(value) || typeof value !== 'object') throw new Error('请求参数必须是 JSON 对象。');
  edits.set(request.caseId, { caseId:request.caseId, accepted:true, input:value, expectedStatus:Number(fields.get('status')) });
  dialog.close();
  renderReview();
}

async function saveReview() {
  const result = await api('/runs/' + report.run.id + '/review', [...edits.values()]);
  useReport(result);
  renderReview();
  exportCases();
}

function exportCases() {
  showDialog('导出 V2 用例', `<p>已保存 ${report.review.cases.length} 条审核后的用例。可下载 JSON，也可直接复制。</p>
    <textarea id="case-preview" aria-label="审核后的 JSON" rows="10" readonly>${esc(JSON.stringify(report.review.cases,null,2))}</textarea>
    <div class="actions"><button data-act="copy-cases">复制 JSON</button>
      <a class="attachment" download href="/api/runs/${esc(report.run.id)}/cases.json">下载 JSON</a></div>`);
}

function renderHistory() {
  const rows = overview.history.filter(entry => historySource === 'all' || entry.sourceId === historySource);
  main.innerHTML = `<div class="toolbar"><div><h1>实验记录</h1><p class="muted">按运行时间倒序，自动结果与审核选择分别保存。</p></div>
    <div class="actions"><select id="history-source" aria-label="筛选样本组">${option('all','全部样本',historySource)}${sources(historySource)}</select>
      <button data-act="history-export" ${rows.length ? '' : 'disabled'}>导出记录清单</button></div></div>
    <section class="panel"><div class="spread table-heading"><h2>运行明细 <small>${rows.length} 次</small></h2></div>
    ${rows.length ? `<div class="table-wrap"><table class="history-table"><thead><tr>
    <th>运行时间</th><th>样本</th><th>实验方案</th><th>新增</th><th>变更点覆盖</th><th>审核状态</th><th>操作</th>
    </tr></thead><tbody>${rows.map(entry => `<tr>
    <td>${showDate(entry.createdAt)}</td><td>${esc(entry.title)}</td><td>${entry.mode} · ${label[entry.mode]}
    ${entry.state === 'failed' ? '<span class="error"> 失败</span>' : ''}</td><td>${entry.added} 条</td>
    <td>${entry.total && entry.state !== 'failed' ? `${entry.covered}/${entry.total}　${ratio(entry.covered,entry.total)}` : '—'}</td>
    <td>${entry.reviewed ? '已审核' : '待审核'}</td><td><button class="text" data-act="open-run" data-id="${esc(entry.id)}">查看 →</button></td></tr>`).join('')}
    </tbody></table></div>` : '<p class="placeholder">暂无记录。运行一次实验后，可在这里对照不同方案。</p>'}</section>`;
}

function showFiles() {
  showDialog('查看源文件', `<p>${esc(analysis.title)}</p>
    ${[['v1','旧版接口'],['v2','新版接口'],['cases','历史用例']].map(([key,title]) => `<div class="spread foot">
      <span>${title} · ${code(key === 'cases' ? 'cases-v1.json' : key + '.json')}</span>
      <button class="small" data-act="file" data-key="${key}">下载 JSON</button>
    </div>`).join('')}`);
}

async function handleAction(button) {
  const {act,index,key,id} = button.dataset;
  switch (act) {
    case 'close': dialog.close(); break;
    case 'model': showModel(); break;
    case 'import': showImport(); break;
    case 'files': showFiles(); break;
    case 'file': {
      const bundle = await api('/sources/' + analysis.sourceId + '/files');
      download(key === 'cases' ? 'cases-v1' : key, bundle[key]);
      break;
    }
    case 'run-mode':
      mode = button.dataset.mode;
      pending = null;
      await startRun();
      break;
    case 'confirm-model': await startRun(); break;
    case 'route':
      operationIndex = Number(index);
      filter = 'all';
      renderDetail();
      break;
    case 'filter':
      filter = key;
      if (tab === 'analysis') renderDetail();
      else renderReview();
      break;
    case 'open-run':
      useReport(await api('/runs/' + id));
      location.hash = 'review';
      break;
    case 'all':
    case 'none':
      edits.forEach(edit => { edit.accepted = act === 'all'; });
      renderReview();
      break;
    case 'edit': showEdit(Number(index)); break;
    case 'review': await saveReview(); break;
    case 'export': exportCases(); break;
    case 'copy-cases':
      try {
        await navigator.clipboard.writeText($('#case-preview').value);
        button.textContent = '已复制';
      } catch {
        $('#case-preview').select();
        $('#error').textContent = '已选中内容，请按 Ctrl+C 复制。';
      }
      break;
    case 'evidence':
      showDialog('导出实验记录', `<p>包含原始候选、筛选依据、逐条实测结果、评分明细和当前审核状态。</p>
        <div class="actions"><a class="attachment" href="/api/runs/${esc(report.run.id)}/report.json" download>下载实验 JSON</a></div>`);
      break;
    case 'history-export':
      download('case-delta-history',overview.history.filter(row => historySource === 'all' || row.sourceId === historySource));
      break;
  }
}

async function navigate() {
  const value = location.hash.slice(1);
  tab = Object.hasOwn(pages,value) ? value : 'analysis';
  filter = 'all';
  document.title = pages[tab] + ' · CaseDelta';
  document.querySelectorAll('nav a').forEach(anchor => {
    if (anchor.dataset.tab === tab) anchor.setAttribute('aria-current','page');
    else anchor.removeAttribute('aria-current');
  });
  await refresh();
  if (!analysis) {
    const last = localStorage.getItem('case-delta-source');
    const source = overview.sources.some(item => item.id === last) ? last : 'dev';
    analysis = await api('/sources/' + source);
  }
  if (tab === 'review') {
    if (!report && overview.history.length) useReport(await api('/runs/' + overview.history[0].id));
    renderReview();
  } else if (tab === 'history') {
    renderHistory();
  } else {
    renderAnalysis();
  }
  window.scrollTo(0,0);
}

document.addEventListener('click', event => {
  const button = event.target.closest('button[data-act]');
  if (button) guarded(() => handleAction(button));
});
document.addEventListener('change', event => {
  const field = event.target;
  if (field.id === 'source') {
    guarded(async () => {
      const result = await api('/sources/' + field.value);
      localStorage.setItem('case-delta-source', result.sourceId);
      selectAnalysis(result);
    });
  }
  if (field.id === 'history-source') {
    historySource = field.value;
    renderHistory();
  }
  if (field.dataset.edit !== undefined) {
    const id = report.run.outcomes[Number(field.dataset.edit)].request.caseId;
    edits.get(id).accepted = field.checked;
    $('#decisions').textContent = decisionText([...edits.values()].filter(item => item.accepted).length);
  }
});
dialog.addEventListener('submit', event => {
  event.preventDefault();
  const form = event.target;
  if (form.id === 'upload') guarded(() => importFiles(form));
  if (form.id === 'edit-form') guarded(() => applyEdit(form));
});
window.addEventListener('hashchange', () => guarded(navigate));
guarded(navigate);
