/* ==========================================================================
   suppliers.js — Fornecedores › Controlar Fornecedores.

   Carrega fornecedores, fichas de qualificação e documentos vigentes em
   paralelo e monta tudo no cliente: a ficha vigente de cada fornecedor é a de
   data de qualificação mais recente, e os documentos vigentes de todas as
   fichas dele definem a situação documental (vencido, vencendo em até 7 dias,
   em dia ou sem documentos).

   Na tela: indicadores, a faixa "Pedem atenção agora" com os documentos
   vencidos e a vencer, a lista filtrável/ordenável e o dossiê do fornecedor
   (documentos com versões anteriores, dados cadastrais e fichas), de onde se
   adiciona documento, renova documento e registra uma nova ficha.
   ========================================================================== */

import '../shell.js';
import { api, ApiError } from '../api.js';
import { ICONS } from '../icons.js';
import { openCustomModal, mountFormFields } from '../modal.js';
import { renderTable } from '../data-table.js';
import { toast, normalize, consumeQueryParam, setFieldError } from '../ui.js';
import { todayIso, fromIso, toIso, formatDay, dateTimeFormat, intFormat, percentFormat } from '../format.js';
import {
    APPROVED_RESULT_ID, EXPIRY_WARNING_DAYS, MB, UFS, onlyDigits, cnpjChars, formatCnpj, formatPhone, formatZip,
    formatSize, plural, fileKind, fileUrl, opensInline, resultTone, docStatus, docStatusText, compareDocuments,
    supplierDocHealth, healthText, HEALTH_ORDER,
} from './supplier-format.js';

const PAGE_SIZE = 20;
const ATTENTION_PREVIEW = 6;
const MAX_FILE_BYTES = 8 * MB;
const ACCEPT = '.pdf,.jpg,.jpeg,.png,.doc,.docx,.xls,.xlsx';
const EMPTY = '—';

const ENDPOINTS = {
    suppliers: 'api/suppliers',
    qualifications: 'api/supplier-qualifications',
    documents: 'api/supplier-qualifications/documents',
};

const LOOKUPS = {
    categories: 'api/supply-categories',
    results: 'api/qualification-results',
};

// Tom visual de cada situação (documento ou fornecedor)
const STATUS_TONE = { expired: 'expired', expiring: 'expiring', valid: 'valid', ok: 'valid', noExpiry: 'neutral', none: 'neutral' };
const STATUS_ICON = { expired: 'alert', expiring: 'clock', valid: 'check', ok: 'check', noExpiry: 'minus', none: 'minus' };

// Ordenação: direção inicial de cada coluna ao ser escolhida
const DEFAULT_DIR = { name: 'asc', documents: 'asc', qualification: 'desc', created: 'desc' };

/* Elementos e estado ------------------------------------------------------- */

const kpisEl = document.querySelector('[data-kpis]');
const attentionEl = document.querySelector('[data-attention]');
const attentionList = attentionEl.querySelector('[data-attention-list]');
const attentionDescription = attentionEl.querySelector('[data-attention-description]');
const attentionMore = attentionEl.querySelector('[data-attention-more]');
const filtersForm = document.querySelector('[data-filters]');
const filtersToggle = document.querySelector('[data-filters-toggle]');
const filtersToggleLabel = document.querySelector('[data-filters-toggle-label]');
const clearButton = filtersForm.querySelector('[data-filters-clear]');
const scopeEl = document.querySelector('[data-scope]');
const resultsEl = document.querySelector('[data-results]');
const tableEl = document.querySelector('[data-table]');
const pager = document.querySelector('[data-pager]');
const pageStatus = pager.querySelector('[data-page-status]');
const inputs = {
    search: filtersForm.elements.search,
    category: filtersForm.elements.category,
    result: filtersForm.elements.result,
    state: filtersForm.elements.state,
    from: filtersForm.elements.from,
    to: filtersForm.elements.to,
};

const state = {
    suppliers: { status: 'loading', rows: [] },
    qualifications: { status: 'loading', rows: [] },
    documents: { status: 'loading', rows: [] },
    lookups: { categories: [], results: [] },
    filters: { search: '', category: '', result: '', state: '', from: '', to: '', scope: '' },
    sort: { key: 'documents', dir: 'asc' },
    page: 1,
    highlightId: null,
    attentionExpanded: false,
};

// Fornecedores já montados com fichas, documentos e situação (refeito quando os dados mudam)
let index = null;
// Histórico completo de cada ficha (versões renovadas), carregado sob demanda no dossiê
const historyCache = new Map();
// Dossiê aberto: re-renderiza depois de recarregar os dados
let openDossierView = null;

let pendingHighlight = Number(consumeQueryParam('destaque')) || null;

kpisEl.querySelectorAll('[data-kpi-icon]').forEach((box) => { box.innerHTML = ICONS[box.dataset.kpiIcon] ?? ''; });
bindFilters();
pager.addEventListener('click', (event) => {
    const button = event.target.closest('[data-page]');
    if (!button || button.disabled) return;
    state.page += button.dataset.page === 'next' ? 1 : -1;
    renderList();
    tableEl.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
});
attentionMore.addEventListener('click', () => {
    state.attentionExpanded = !state.attentionExpanded;
    renderList();
});

// Arquivo solto fora de uma área de upload não deve abrir no navegador
window.addEventListener('dragover', (event) => { if (hasFiles(event)) event.preventDefault(); });
window.addEventListener('drop', (event) => { if (hasFiles(event)) event.preventDefault(); });

renderList();
loadData();
loadLookups();

/* Utilidades de DOM -------------------------------------------------------- */

function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = text;
    return node;
}

function iconNode(name) {
    const wrap = document.createElement('span');
    wrap.innerHTML = ICONS[name] ?? '';
    return wrap.firstElementChild;
}

function hasFiles(event) {
    return Array.from(event.dataTransfer?.types ?? []).includes('Files');
}

function formatDateTime(value) {
    return value ? dateTimeFormat.format(new Date(value)) : null;
}

/* Dados -------------------------------------------------------------------- */

async function loadData(keys = Object.keys(ENDPOINTS)) {
    await Promise.all(keys.map(async (key) => {
        const previous = state[key];
        try {
            const rows = await api.get(ENDPOINTS[key]);
            state[key] = { status: 'ready', rows: Array.isArray(rows) ? rows : [] };
        } catch (error) {
            // Num recarregamento após uma ação, mantém o que já estava na tela
            if (previous.status === 'ready') {
                toast(error.message, { type: 'danger' });
            } else {
                state[key] = { status: 'error', rows: [], error: error.message };
            }
        }
    }));
    index = null;
    fillStateFilter();
    renderList();
    revealPendingHighlight();
    openDossierView?.refresh();
}

async function loadLookups() {
    const failed = [];
    await Promise.all(Object.entries(LOOKUPS).map(async ([key, endpoint]) => {
        try {
            const rows = await api.get(endpoint);
            state.lookups[key] = (Array.isArray(rows) ? rows : [])
                .sort((a, b) => (key === 'results' ? a.id - b.id : String(a.name).localeCompare(String(b.name), 'pt-BR')));
        } catch {
            failed.push(key === 'results' ? 'resultados' : 'categorias');
        }
    }));
    if (failed.length) toast(`Não foi possível carregar ${failed.join(' e ')} para os filtros.`, { type: 'danger' });
    fillLookupFilter(inputs.category, state.lookups.categories, 'Todos', 'inativa');
    fillLookupFilter(inputs.result, state.lookups.results, 'Todos', 'inativo');
    // A ação "Nova ficha" depende dos resultados ativos
    renderList();
    openDossierView?.refresh();
}

function dataStatus() {
    const entries = Object.keys(ENDPOINTS).map((key) => state[key]);
    if (entries.some((entry) => entry.status === 'error')) return 'error';
    if (entries.some((entry) => entry.status === 'loading')) return 'loading';
    return 'ready';
}

function dataError() {
    return Object.keys(ENDPOINTS).map((key) => state[key].error).find(Boolean) ?? 'Não foi possível carregar os fornecedores.';
}

function byQualificationDateDesc(a, b) {
    return String(b.qualificationDate).localeCompare(String(a.qualificationDate)) || b.id - a.id;
}

// Fornecedor + fichas (mais recente primeiro) + documentos vigentes de todas as fichas + situação documental
function entries() {
    if (index) return index;

    const qualificationsBySupplier = new Map();
    const supplierOfQualification = new Map();
    state.qualifications.rows.forEach((qualification) => {
        supplierOfQualification.set(qualification.id, qualification.supplierId);
        if (!qualificationsBySupplier.has(qualification.supplierId)) qualificationsBySupplier.set(qualification.supplierId, []);
        qualificationsBySupplier.get(qualification.supplierId).push(qualification);
    });

    const documentsBySupplier = new Map();
    state.documents.rows.forEach((document_) => {
        const supplierId = supplierOfQualification.get(document_.qualificationId);
        if (supplierId === undefined) return;
        if (!documentsBySupplier.has(supplierId)) documentsBySupplier.set(supplierId, []);
        documentsBySupplier.get(supplierId).push(document_);
    });

    index = state.suppliers.rows.map((supplier) => {
        const qualifications = (qualificationsBySupplier.get(supplier.id) ?? []).sort(byQualificationDateDesc);
        const documents = (documentsBySupplier.get(supplier.id) ?? []).sort(compareDocuments);
        return { supplier, qualifications, current: qualifications[0] ?? null, documents, health: supplierDocHealth(documents) };
    });
    return index;
}

function entryOf(supplierId) {
    return entries().find((entry) => entry.supplier.id === supplierId) ?? null;
}

function activeResults() {
    return state.lookups.results.filter((row) => row.isActive !== false);
}

/* Filtros ------------------------------------------------------------------ */

function fillLookupFilter(select, rows, allLabel, inactiveWord) {
    const selected = select.value;
    select.replaceChildren(new Option(allLabel, ''), ...rows.map((row) => (
        new Option(row.isActive === false ? `${row.name} (${inactiveWord})` : row.name, String(row.id))
    )));
    select.value = select.querySelector(`option[value="${CSS.escape(selected)}"]`) ? selected : '';
}

// Só as UFs que aparecem nos fornecedores (a lista fica curta)
function fillStateFilter() {
    const present = new Set(state.suppliers.rows.map((supplier) => supplier.state).filter(Boolean));
    const selected = inputs.state.value;
    inputs.state.replaceChildren(new Option('Todas', ''), ...UFS.filter((uf) => present.has(uf)).map((uf) => new Option(uf, uf)));
    inputs.state.value = present.has(selected) ? selected : '';
}

function bindFilters() {
    filtersForm.addEventListener('submit', (event) => event.preventDefault());

    filtersForm.addEventListener('input', (event) => {
        const name = event.target.name;
        if (!(name in state.filters)) return;
        state.filters[name] = event.target.value;
        // "até" nunca antes de "de"
        inputs.to.min = state.filters.from;
        inputs.from.max = state.filters.to;
        state.page = 1;
        renderList();
    });

    filtersForm.addEventListener('reset', () => {
        Object.keys(state.filters).forEach((key) => { state.filters[key] = ''; });
        inputs.to.min = '';
        inputs.from.max = '';
        state.page = 1;
        // O reset do form atualiza os campos depois do evento
        requestAnimationFrame(renderList);
    });

    scopeEl.addEventListener('click', (event) => {
        const button = event.target.closest('[data-scope-value]');
        if (!button) return;
        state.filters.scope = button.dataset.scopeValue;
        state.page = 1;
        renderList();
    });

    filtersToggle.addEventListener('click', () => {
        const open = !filtersForm.classList.contains('is-open');
        filtersForm.classList.toggle('is-open', open);
        filtersToggle.setAttribute('aria-expanded', String(open));
        if (open) inputs.search.focus();
    });
}

function activeFilterCount() {
    return Object.values(state.filters).filter((value) => value !== '').length;
}

function matchesSearch(entry, term) {
    if (!term) return true;
    const { supplier } = entry;
    const text = normalize([
        supplier.corporateName, supplier.tradeName, supplier.contactName, supplier.email,
        supplier.cnpj, formatCnpj(supplier.cnpj), supplier.supplyCategoryName,
    ].join(' '));
    if (text.includes(normalize(term))) return true;
    // CNPJ digitado com ou sem máscara
    const compact = cnpjChars(term);
    return compact.length >= 3 && supplier.cnpj.includes(compact);
}

function filteredEntries(all) {
    const { search, category, result, state: uf, from, to, scope } = state.filters;
    const term = search.trim();
    return all.filter((entry) => {
        const date = entry.current?.qualificationDate ?? '';
        return matchesSearch(entry, term)
            && (!category || String(entry.supplier.supplyCategoryId) === category)
            && (!result || String(entry.current?.resultId ?? '') === result)
            && (!uf || entry.supplier.state === uf)
            && (!from || (date && date >= from))
            && (!to || (date && date <= to))
            && (!scope || entry.health.status === scope);
    });
}

function sortEntries(rows) {
    const { key, dir } = state.sort;
    const factor = dir === 'asc' ? 1 : -1;
    const compare = {
        name: (a, b) => a.supplier.corporateName.localeCompare(b.supplier.corporateName, 'pt-BR'),
        qualification: (a, b) => String(a.current?.qualificationDate ?? '').localeCompare(String(b.current?.qualificationDate ?? '')),
        // Urgência: vencidos, vencendo, sem documentos, em dia; dentro de cada grupo, o vencimento mais próximo
        documents: (a, b) => (HEALTH_ORDER[a.health.status] - HEALTH_ORDER[b.health.status])
            || String(a.health.next?.expiryDate ?? '9999').localeCompare(String(b.health.next?.expiryDate ?? '9999')),
        created: (a, b) => String(a.supplier.createdAt).localeCompare(String(b.supplier.createdAt)),
    }[key];
    return [...rows].sort((a, b) => (compare(a, b) * factor)
        || a.supplier.corporateName.localeCompare(b.supplier.corporateName, 'pt-BR'));
}

function onSort(key) {
    state.sort = state.sort.key === key
        ? { key, dir: state.sort.dir === 'asc' ? 'desc' : 'asc' }
        : { key, dir: DEFAULT_DIR[key] ?? 'asc' };
    state.page = 1;
    renderList();
}

/* Células e selos ---------------------------------------------------------- */

function resultBadge(qualification) {
    if (!qualification) return el('span', 'badge badge--muted', 'Sem ficha');
    return el('span', `badge result-badge result-badge--${resultTone(qualification)}`, qualification.resultName);
}

function statusChip(status, text, title) {
    const chip = el('span', `doc-status doc-status--${STATUS_TONE[status]}`);
    chip.append(iconNode(STATUS_ICON[status]), el('span', null, text));
    if (title) chip.title = title;
    return chip;
}

function documentChip(document_) {
    const status = docStatus(document_);
    const title = document_.hasExpiry && document_.expiryDate ? `Validade: ${formatDay(document_.expiryDate)}` : null;
    return statusChip(status, docStatusText(document_), title);
}

function typeBadge(file, { small = false } = {}) {
    const kind = file ? fileKind(file) : null;
    const badge = el('span', `doc-type${small ? ' doc-type--sm' : ''} doc-type--${kind?.tone ?? 'empty'}`, kind?.label ?? '');
    badge.setAttribute('aria-hidden', 'true');
    return badge;
}

// Abre (PDF/imagem, nova aba) ou baixa (Office) o arquivo do documento
function fileLink(document_, { variant = 'secondary' } = {}) {
    const inline = opensInline(document_);
    const link = el('a', `btn btn--${variant} btn--sm`);
    link.href = fileUrl(document_);
    if (inline) {
        link.target = '_blank';
        link.rel = 'noopener';
    } else {
        link.setAttribute('download', '');
    }
    const label = inline ? 'Abrir' : 'Baixar';
    link.append(iconNode(inline ? 'external' : 'download'), el('span', null, label));
    link.setAttribute('aria-label', `${label} ${document_.file?.originalName ?? document_.name}`);
    return link;
}

function supplierCell(entry) {
    const { supplier } = entry;
    const cell = el('div', 'supplier-cell');
    cell.append(el('span', 'supplier-cell__name', supplier.corporateName));
    cell.append(el('span', 'supplier-cell__cnpj', formatCnpj(supplier.cnpj)));
    if (supplier.tradeName) cell.append(el('span', 'supplier-cell__trade', supplier.tradeName));
    return cell;
}

function qualificationCell(entry) {
    if (!entry.current) return el('span', 'cell-muted', 'Sem ficha');
    const cell = el('div', 'stack-cell');
    cell.append(el('span', null, formatDay(entry.current.qualificationDate)));
    if (entry.qualifications.length > 1) cell.append(el('span', 'stack-cell__sub', plural(entry.qualifications.length, 'ficha', 'fichas')));
    return cell;
}

function healthCell(entry) {
    const cell = el('div', 'stack-cell');
    const { health } = entry;
    const title = health.next ? `Próximo vencimento: ${formatDay(health.next.expiryDate)}` : null;
    cell.append(statusChip(health.status, healthText(health), title));
    if (health.total) cell.append(el('span', 'stack-cell__sub', plural(health.total, 'documento', 'documentos')));
    return cell;
}

// Função (içada) e não const: renderList() já roda na carga do módulo, antes desta linha
function tableColumns() {
    return [
        { label: 'Fornecedor', sortKey: 'name', className: 'col-stack-full', render: supplierCell },
        { label: 'Fornecimento', className: 'suppliers-col-category', render: (entry) => entry.supplier.supplyCategoryName },
        { label: 'Resultado', render: (entry) => resultBadge(entry.current) },
        { label: 'Qualificação', sortKey: 'qualification', className: 'col-nowrap', render: qualificationCell },
        { label: 'Documentos', sortKey: 'documents', className: 'col-nowrap', render: healthCell },
        {
            label: 'Cadastro', sortKey: 'created', className: 'col-nowrap suppliers-col-created',
            render: (entry) => (entry.supplier.createdAt ? formatDay(toIso(new Date(entry.supplier.createdAt))) : null),
        },
    ];
}

/* Lista -------------------------------------------------------------------- */

function renderList() {
    const status = dataStatus();
    const all = status === 'ready' ? entries() : [];
    const filtered = filteredEntries(all);
    const sorted = sortEntries(filtered);

    const totalPages = Math.max(1, Math.ceil(sorted.length / PAGE_SIZE));
    state.page = Math.min(Math.max(1, state.page), totalPages);
    const start = (state.page - 1) * PAGE_SIZE;
    const pageRows = sorted.slice(start, start + PAGE_SIZE);

    renderTable(tableEl, {
        state: status,
        columns: tableColumns(),
        rows: pageRows,
        rowClass: (entry) => (entry.supplier.id === state.highlightId ? 'is-highlight' : ''),
        actions: (entry) => [
            { icon: 'eye', label: 'Ver fornecedor', onClick: () => openDossier(entry.supplier.id, { tab: 'data' }) },
            { icon: 'file', label: 'Documentos', onClick: () => openDossier(entry.supplier.id, { tab: 'documents' }) },
            {
                icon: 'refresh', label: 'Nova ficha de qualificação',
                onClick: () => openDossier(entry.supplier.id, { tab: 'qualifications', form: { type: 'qualification' } }),
                disabledReason: qualificationBlockedReason(),
            },
        ],
        empty: all.length === 0
            ? { title: 'Nenhum fornecedor cadastrado', text: 'Use "Cadastrar fornecedor" para incluir o primeiro.' }
            : { title: 'Nenhum fornecedor encontrado', text: 'Revise a busca, a situação escolhida ou limpe os filtros.' },
        errorText: dataError(),
        onRetry: () => {
            Object.keys(ENDPOINTS).forEach((key) => { state[key] = { status: 'loading', rows: [] }; });
            renderList();
            loadData();
        },
        sort: state.sort,
        onSort,
        stack: true,
    });

    pager.hidden = status !== 'ready' || totalPages <= 1;
    pager.querySelector('[data-page="prev"]').disabled = state.page <= 1;
    pager.querySelector('[data-page="next"]').disabled = state.page >= totalPages;
    pageStatus.textContent = `Página ${state.page} de ${totalPages}`;

    renderResults(status, all.length, sorted.length, start, pageRows.length);
    renderKpis(status, filtered, all.length);
    renderAttention(status, all);
    renderFilterState();
}

function renderResults(status, all, total, start, shown) {
    resultsEl.replaceChildren();
    if (status !== 'ready') return;
    const strong = (text) => el('strong', null, text);
    if (total === 0) {
        resultsEl.append(`0 de ${intFormat.format(all)} fornecedores`);
        return;
    }
    resultsEl.append(
        'Exibindo ', strong(`${intFormat.format(start + 1)}–${intFormat.format(start + shown)}`),
        ' de ', strong(intFormat.format(total)), total === 1 ? ' fornecedor' : ' fornecedores',
        total !== all ? ` (filtrados de ${intFormat.format(all)})` : '',
    );
}

function renderFilterState() {
    // A situação (segmented) fica à vista; o contador do botão conta só o formulário
    const count = activeFilterCount() - (state.filters.scope ? 1 : 0);
    clearButton.disabled = activeFilterCount() === 0;
    filtersToggleLabel.textContent = count ? `Filtros (${count})` : 'Filtros';
    [inputs.category, inputs.result, inputs.state, inputs.from, inputs.to].forEach((input) => {
        input.classList.toggle('is-set', input.value !== '');
    });
    scopeEl.querySelectorAll('[data-scope-value]').forEach((button) => {
        button.setAttribute('aria-pressed', String(button.dataset.scopeValue === state.filters.scope));
    });
}

// Pisca a linha do fornecedor (ex.: vindo do cadastro com ?destaque=id), indo para a página dela
function revealPendingHighlight() {
    if (!pendingHighlight || dataStatus() !== 'ready') return;
    const id = pendingHighlight;
    pendingHighlight = null;
    const position = sortEntries(filteredEntries(entries())).findIndex((entry) => entry.supplier.id === id);
    if (position < 0) return;
    state.page = Math.floor(position / PAGE_SIZE) + 1;
    flashRow(id);
}

function flashRow(id) {
    state.highlightId = id;
    renderList();
    tableEl.querySelector('tr.is-highlight')?.scrollIntoView({ block: 'center', behavior: 'smooth' });
    setTimeout(() => {
        if (state.highlightId !== id) return;
        state.highlightId = null;
        tableEl.querySelectorAll('tr.is-highlight').forEach((tr) => tr.classList.remove('is-highlight'));
    }, 2600);
}

/* Indicadores -------------------------------------------------------------- */

function setKpi(name, value, hint) {
    kpisEl.querySelector(`[data-kpi="${name}"]`).replaceChildren(value);
    kpisEl.querySelector(`[data-kpi-hint="${name}"]`).textContent = hint ?? '';
}

function renderKpis(status, filtered, allCount) {
    if (status === 'loading') return; // os esqueletos do HTML ficam
    const meterFill = kpisEl.querySelector('[data-kpi-meter-fill]');
    if (status === 'error') {
        ['total', 'approved', 'expired', 'expiring'].forEach((name) => setKpi(name, '–', 'Dados indisponíveis'));
        meterFill.style.width = '0%';
        return;
    }

    const total = filtered.length;
    setKpi('total', intFormat.format(total), total !== allCount ? `de ${intFormat.format(allCount)} cadastrados` : 'Cadastrados no sistema');

    const tones = { approved: 0, restricted: 0, rejected: 0 };
    filtered.forEach((entry) => { if (entry.current) tones[resultTone(entry.current)]++; });
    const share = total ? tones.approved / total : 0;
    meterFill.style.width = `${(share * 100).toFixed(1)}%`;
    kpisEl.querySelector('[data-kpi-meter]').setAttribute('aria-label', `${percentFormat.format(share)} dos fornecedores aprovados`);
    const others = [
        tones.restricted && `${intFormat.format(tones.restricted)} com restrição`,
        tones.rejected && plural(tones.rejected, 'reprovado', 'reprovados'),
    ].filter(Boolean);
    setKpi('approved', intFormat.format(tones.approved), total ? `${percentFormat.format(share)} do total${others.length ? `; ${others.join(', ')}` : ''}` : '');

    const expiredSuppliers = filtered.filter((entry) => entry.health.counts.expired);
    const expiringSuppliers = filtered.filter((entry) => entry.health.counts.expiring);
    const sum = (rows, key) => rows.reduce((acc, entry) => acc + entry.health.counts[key], 0);
    setKpi('expired', intFormat.format(sum(expiredSuppliers, 'expired')), expiredSuppliers.length
        ? `Em ${plural(expiredSuppliers.length, 'fornecedor', 'fornecedores')}`
        : 'Nenhum documento vencido');
    setKpi('expiring', intFormat.format(sum(expiringSuppliers, 'expiring')), expiringSuppliers.length
        ? `Em ${plural(expiringSuppliers.length, 'fornecedor', 'fornecedores')}`
        : `Nada vence nos próximos ${EXPIRY_WARNING_DAYS} dias`);
    kpisEl.querySelector('.kpi--expired').classList.toggle('is-alert', sum(expiredSuppliers, 'expired') > 0);
    kpisEl.querySelector('.kpi--expiring').classList.toggle('is-alert', sum(expiringSuppliers, 'expiring') > 0);
}

/* Pedem atenção agora ------------------------------------------------------ */

function renderAttention(status, all) {
    attentionList.setAttribute('aria-busy', String(status === 'loading'));
    if (status === 'loading') return;

    if (status === 'error') {
        attentionEl.dataset.tone = 'neutral';
        attentionMore.hidden = true;
        attentionDescription.textContent = 'Os documentos não puderam ser carregados.';
        attentionList.replaceChildren(el('li', 'attention__empty', 'Recarregue a página ou use "Tentar novamente" na lista abaixo.'));
        return;
    }

    // Todos os fornecedores, independente dos filtros: é o painel do que precisa ser feito
    const items = all
        .flatMap((entry) => entry.documents.map((document_) => ({ entry, document: document_ })))
        .filter(({ document: document_ }) => ['expired', 'expiring'].includes(docStatus(document_)))
        .sort((a, b) => compareDocuments(a.document, b.document));
    const expired = items.filter(({ document: document_ }) => docStatus(document_) === 'expired').length;
    const expiring = items.length - expired;

    attentionEl.dataset.tone = expired ? 'danger' : expiring ? 'warning' : 'clear';
    attentionDescription.textContent = items.length
        ? [
            expired && plural(expired, 'documento vencido', 'documentos vencidos'),
            expiring && `${plural(expiring, 'documento vence', 'documentos vencem')} nos próximos ${EXPIRY_WARNING_DAYS} dias`,
        ].filter(Boolean).join(' e ').replace(/^./, (c) => c.toUpperCase()) + '.'
        : `Documentos vencidos ou que vencem nos próximos ${EXPIRY_WARNING_DAYS} dias aparecem aqui.`;

    if (!items.length) {
        const empty = el('li', 'attention__empty attention__empty--clear');
        empty.append(iconNode('check'), el('span', null, 'Tudo em dia: nenhum documento vencido ou vencendo agora.'));
        attentionList.replaceChildren(empty);
        attentionMore.hidden = true;
        return;
    }

    const visible = state.attentionExpanded ? items : items.slice(0, ATTENTION_PREVIEW);
    attentionList.replaceChildren(...visible.map(({ entry, document: document_ }) => attentionItem(entry, document_)));
    attentionMore.hidden = items.length <= ATTENTION_PREVIEW;
    attentionMore.textContent = state.attentionExpanded ? 'Mostrar menos' : `Ver todos (${intFormat.format(items.length)})`;
    attentionMore.setAttribute('aria-expanded', String(state.attentionExpanded));
}

function attentionItem(entry, document_) {
    const status = docStatus(document_);
    const item = el('li', `attention__item attention__item--${STATUS_TONE[status]}`);

    const main = el('div', 'attention__main');
    main.append(el('span', 'attention__doc', document_.name));
    const supplierButton = el('button', 'attention__supplier', entry.supplier.corporateName);
    supplierButton.type = 'button';
    supplierButton.setAttribute('aria-label', `Ver documentos de ${entry.supplier.corporateName}`);
    supplierButton.addEventListener('click', () => openDossier(entry.supplier.id, { tab: 'documents', highlightDocId: document_.id }));
    main.append(supplierButton);

    const when = el('div', 'attention__when');
    when.append(documentChip(document_), el('span', 'attention__date', `Validade ${formatDay(document_.expiryDate)}`));

    const actions = el('div', 'attention__actions');
    const renew = el('button', 'btn btn--primary btn--sm');
    renew.type = 'button';
    renew.append(iconNode('refresh'), el('span', null, 'Renovar'));
    renew.setAttribute('aria-label', `Renovar ${document_.name} de ${entry.supplier.corporateName}`);
    renew.addEventListener('click', () => openDossier(entry.supplier.id, { tab: 'documents', form: { type: 'renew', documentId: document_.id } }));
    actions.append(fileLink(document_), renew);

    item.append(typeBadge(document_.file, { small: true }), main, when, actions);
    return item;
}

/* Dossiê do fornecedor ----------------------------------------------------- */

function qualificationBlockedReason() {
    if (!activeResults().length) return 'Não há resultados de qualificação ativos. Cadastre um em Fornecedores › Configurações.';
    return null;
}

function documentBlockedReason(entry) {
    if (!entry.current) return 'Este fornecedor ainda não tem ficha de qualificação. Registre uma ficha para anexar documentos.';
    return null;
}

/**
 * Dossiê em modal largo com três abas (Documentos, Qualificações, Dados) e
 * uma vista de formulário (adicionar documento, renovar, nova ficha).
 * options: { tab, form: { type: 'document' | 'renew' | 'qualification', documentId }, highlightDocId }
 */
function openDossier(supplierId, options = {}) {
    const start = entryOf(supplierId);
    if (!start) return;

    return openCustomModal({
        title: start.supplier.corporateName,
        description: `CNPJ ${formatCnpj(start.supplier.cnpj)}`,
        iconName: 'truck',
        size: 'xl',
        render: (context) => renderDossier(supplierId, options, context),
    }).finally(() => { openDossierView = null; });
}

function renderDossier(supplierId, options, { form, body, footer, alert, finish, setBusy, showAlert, makeButton, setButtonBusy }) {
    body.classList.add('dossier');
    const view = {
        tab: options.tab ?? 'documents',
        form: null,
        highlightDocId: options.highlightDocId ?? null,
        highlightQualificationId: null,
        openVersions: new Set(),
        busy: false,
    };
    const entry = () => entryOf(supplierId);
    const ids = { documents: `dossier-docs-${supplierId}`, qualifications: `dossier-quals-${supplierId}`, data: `dossier-data-${supplierId}` };

    /* Estrutura */
    const strip = el('dl', 'dossier-strip');

    const tablist = el('div', 'segmented dossier-tabs');
    tablist.setAttribute('role', 'tablist');
    tablist.setAttribute('aria-label', 'Dossiê do fornecedor');
    const order = ['documents', 'qualifications', 'data'];
    const tabs = Object.fromEntries(order.map((key) => {
        const tab = el('button', 'segmented__option');
        tab.type = 'button';
        tab.id = `${ids[key]}-tab`;
        tab.setAttribute('role', 'tab');
        tab.setAttribute('aria-controls', ids[key]);
        tab.addEventListener('click', () => switchTab(key));
        tablist.append(tab);
        return [key, tab];
    }));
    tablist.addEventListener('keydown', (event) => {
        if (!['ArrowLeft', 'ArrowRight'].includes(event.key)) return;
        event.preventDefault();
        const step = event.key === 'ArrowRight' ? 1 : -1;
        switchTab(order[(order.indexOf(view.tab) + step + order.length) % order.length], { focusTab: true });
    });

    const panels = Object.fromEntries(order.map((key) => {
        const panel = el('section', 'dossier-panel');
        panel.id = ids[key];
        panel.setAttribute('role', 'tabpanel');
        panel.setAttribute('aria-labelledby', tabs[key].id);
        panel.tabIndex = -1;
        return [key, panel];
    }));
    const formPanel = el('section', 'dossier-panel dossier-form');

    body.append(strip, tablist, ...Object.values(panels), formPanel);

    /* Rodapé: muda conforme a aba e a vista */
    const close = makeButton('Fechar', 'secondary');
    const addDocument = makeButton('Adicionar documento', 'primary');
    addDocument.querySelector('.btn__spinner').after(iconNode('plus'));
    const newQualification = makeButton('Nova ficha de qualificação', 'primary');
    newQualification.querySelector('.btn__spinner').after(iconNode('plus'));
    const back = makeButton('Voltar', 'secondary');
    const submit = makeButton('Salvar', 'primary', 'submit');
    footer.append(close, back, addDocument, newQualification, submit);

    close.addEventListener('click', () => finish(false));
    back.addEventListener('click', () => closeForm());
    addDocument.addEventListener('click', () => openForm({ type: 'document' }));
    newQualification.addEventListener('click', () => openForm({ type: 'qualification' }));

    let formController = null; // { submitLabel, busyLabel, submit() }
    form.addEventListener('submit', async () => {
        if (!view.form || view.busy || !formController) return;
        await formController.submit();
    });

    openDossierView = { refresh: renderAll };
    renderAll();
    switchTab(view.tab);
    if (options.form) openForm(options.form);

    /* Navegação */

    function switchTab(key, { focusTab = false } = {}) {
        view.tab = key;
        order.forEach((name) => {
            const selected = name === key;
            tabs[name].setAttribute('aria-selected', String(selected));
            tabs[name].setAttribute('aria-pressed', String(selected));
            tabs[name].tabIndex = selected ? 0 : -1;
        });
        renderVisibility();
        if (focusTab) tabs[key].focus();
    }

    function renderVisibility() {
        const inForm = Boolean(view.form);
        tablist.hidden = inForm;
        order.forEach((name) => { panels[name].hidden = inForm || name !== view.tab; });
        formPanel.hidden = !inForm;
        close.hidden = inForm;
        back.hidden = !inForm;
        submit.hidden = !inForm;
        addDocument.hidden = inForm || view.tab !== 'documents';
        newQualification.hidden = inForm || view.tab !== 'qualifications';

        const current = entry();
        const documentReason = current ? documentBlockedReason(current) : null;
        addDocument.disabled = Boolean(documentReason);
        addDocument.title = documentReason ?? '';
        const qualificationReason = qualificationBlockedReason();
        newQualification.disabled = Boolean(qualificationReason);
        newQualification.title = qualificationReason ?? '';
    }

    function openForm(spec) {
        const current = entry();
        if (!current) return;
        if (spec.type === 'document' && documentBlockedReason(current)) return;
        if (spec.type === 'qualification' && qualificationBlockedReason()) {
            toast(qualificationBlockedReason(), { type: 'danger' });
            return;
        }
        const target = spec.type === 'renew' ? current.documents.find((document_) => document_.id === spec.documentId) : null;
        if (spec.type === 'renew' && !target) return;

        view.form = spec;
        showAlert(null);
        formController = {
            document: () => buildDocumentForm(current),
            renew: () => buildRenewForm(current, target),
            qualification: () => buildQualificationForm(current),
        }[spec.type]();
        submit.lastElementChild.textContent = formController.submitLabel;
        renderVisibility();
        formPanel.scrollTop = 0;
        formController.focus?.();
    }

    function closeForm(tab) {
        view.form = null;
        formController = null;
        formPanel.replaceChildren();
        showAlert(null);
        if (tab) switchTab(tab);
        else renderVisibility();
    }

    function setSaving(saving, label) {
        view.busy = saving;
        setBusy(saving);
        setButtonBusy(submit, saving, label ?? formController?.busyLabel ?? 'Salvando...', formController?.submitLabel ?? 'Salvar');
        back.disabled = saving;
    }

    /* Renderização */

    function renderAll() {
        const current = entry();
        if (!current) return;
        renderStrip(current);
        tabs.documents.textContent = `Documentos (${current.documents.length})`;
        tabs.qualifications.textContent = `Qualificações (${current.qualifications.length})`;
        tabs.data.textContent = 'Dados';
        renderDocumentsPanel(current);
        renderQualificationsPanel(current);
        renderDataPanel(current);
        renderVisibility();
    }

    function renderStrip(current) {
        const items = [
            ['CNPJ', formatCnpj(current.supplier.cnpj), 'is-mono'],
            ['Fornecimento', current.supplier.supplyCategoryName],
            ['Resultado vigente', resultBadge(current.current)],
            ['Documentos', statusChip(current.health.status, healthText(current.health))],
        ];
        strip.replaceChildren(...items.map(([label, value, className]) => {
            const row = el('div');
            const dd = el('dd', className);
            if (value instanceof Node) dd.append(value);
            else {
                dd.textContent = value || EMPTY;
                dd.title = value || '';
            }
            row.append(el('dt', null, label), dd);
            return row;
        }));
    }

    /* Aba Documentos */

    function renderDocumentsPanel(current) {
        const panel = panels.documents;
        const { documents, health } = current;

        if (!documents.length) {
            const empty = el('div', 'empty dossier-empty');
            const icon = el('span', 'empty__icon');
            icon.append(iconNode('file'));
            empty.append(icon, el('p', 'empty__title', 'Nenhum documento anexado'),
                el('p', 'empty__text', documentBlockedReason(current) ?? 'Use "Adicionar documento" para anexar o primeiro à ficha vigente.'));
            panel.replaceChildren(empty);
            return;
        }

        // Resumo por situação: só o que existe
        const summary = el('div', 'dossier-docs__summary');
        [
            ['expired', health.counts.expired, (n) => plural(n, 'vencido', 'vencidos')],
            ['expiring', health.counts.expiring, (n) => `${intFormat.format(n)} vencendo`],
            ['valid', health.counts.valid, (n) => `${intFormat.format(n)} em dia`],
            ['noExpiry', health.counts.noExpiry, (n) => `${intFormat.format(n)} sem validade`],
        ].filter(([, count]) => count).forEach(([status, count, text]) => summary.append(statusChip(status, text(count))));

        const list = el('div', 'dossier-docs');
        documents.forEach((document_) => list.append(documentCard(current, document_)));
        panel.replaceChildren(summary, list);

        if (view.highlightDocId) {
            const card = list.querySelector(`[data-document-id="${view.highlightDocId}"]`);
            view.highlightDocId = null;
            if (card) {
                card.classList.add('is-new');
                requestAnimationFrame(() => card.scrollIntoView({ block: 'nearest', behavior: 'smooth' }));
            }
        }
    }

    function documentCard(current, document_) {
        const status = docStatus(document_);
        const card = el('article', `dossier-doc dossier-doc--${STATUS_TONE[status]}`);
        card.dataset.documentId = String(document_.id);

        const main = el('div', 'dossier-doc__main');
        const head = el('div', 'dossier-doc__head');
        head.append(el('h3', 'dossier-doc__name', document_.name), documentChip(document_));
        main.append(head, el('p', 'dossier-doc__description', document_.description));

        const meta = el('ul', 'dossier-doc__meta');
        if (document_.file) meta.append(el('li', null, `${document_.file.originalName}, ${formatSize(document_.file.sizeBytes)}`));
        if (!document_.isConformity) meta.append(el('li', 'dossier-doc__flag', 'Não conforme'));
        if (current.qualifications.length > 1) {
            const qualification = current.qualifications.find((row) => row.id === document_.qualificationId);
            if (qualification) meta.append(el('li', null, `Ficha de ${formatDay(qualification.qualificationDate)}`));
        }
        const sent = formatDateTime(document_.createdAt);
        if (sent) meta.append(el('li', null, `Enviado em ${sent}${document_.insertedByName ? ` por ${document_.insertedByName}` : ''}`));
        main.append(meta);
        if (document_.notes) main.append(el('p', 'dossier-doc__notes', document_.notes));

        const actions = el('div', 'dossier-doc__actions');
        actions.append(fileLink(document_));
        if (document_.hasExpiry) {
            const renew = el('button', `btn btn--${status === 'expired' || status === 'expiring' ? 'primary' : 'secondary'} btn--sm`);
            renew.type = 'button';
            renew.append(iconNode('refresh'), el('span', null, 'Renovar'));
            renew.setAttribute('aria-label', `Renovar ${document_.name}`);
            renew.addEventListener('click', () => openForm({ type: 'renew', documentId: document_.id }));
            actions.append(renew);
        }

        card.append(typeBadge(document_.file), main, actions);

        // Versões anteriores (cadeia de renovações), carregadas sob demanda
        if (document_.replacesDocumentId) {
            const versions = el('div', 'dossier-doc__versions');
            versions.id = `versions-${document_.id}`;
            const toggle = el('button', 'dossier-doc__versions-toggle');
            toggle.type = 'button';
            toggle.setAttribute('aria-controls', versions.id);
            const expanded = view.openVersions.has(document_.id);
            toggle.setAttribute('aria-expanded', String(expanded));
            toggle.append(iconNode('clock'), el('span', null, expanded ? 'Ocultar versões anteriores' : 'Ver versões anteriores'));
            versions.hidden = !expanded;
            toggle.addEventListener('click', () => {
                const open = toggle.getAttribute('aria-expanded') !== 'true';
                if (open) view.openVersions.add(document_.id);
                else view.openVersions.delete(document_.id);
                toggle.setAttribute('aria-expanded', String(open));
                toggle.lastElementChild.textContent = open ? 'Ocultar versões anteriores' : 'Ver versões anteriores';
                versions.hidden = !open;
                if (open) loadVersions(document_, versions);
            });
            main.append(toggle);
            card.append(versions);
            if (expanded) loadVersions(document_, versions);
        }
        return card;
    }

    async function loadVersions(document_, container) {
        container.replaceChildren(el('p', 'dossier-doc__versions-status', 'Carregando versões...'));
        try {
            if (!historyCache.has(document_.qualificationId)) {
                historyCache.set(document_.qualificationId, api.get(`api/supplier-qualifications/${document_.qualificationId}/documents`));
            }
            const all = await historyCache.get(document_.qualificationId);
            const byId = new Map(all.map((row) => [row.id, row]));
            const chain = [];
            let previous = byId.get(document_.replacesDocumentId);
            while (previous) {
                chain.push(previous);
                previous = previous.replacesDocumentId ? byId.get(previous.replacesDocumentId) : null;
            }
            const list = el('ol', 'doc-versions');
            chain.forEach((version) => {
                const item = el('li', 'doc-version');
                const text = el('div', 'doc-version__text');
                text.append(el('span', 'doc-version__title', version.hasExpiry && version.expiryDate ? `Válido até ${formatDay(version.expiryDate)}` : 'Sem validade'));
                const replacedAt = formatDateTime(version.updatedAt);
                text.append(el('span', 'doc-version__meta', [
                    version.file && `${version.file.originalName}, ${formatSize(version.file.sizeBytes)}`,
                    replacedAt && `renovado em ${replacedAt}${version.updatedByName ? ` por ${version.updatedByName}` : ''}`,
                    !version.isConformity && 'não conforme',
                ].filter(Boolean).join('; ')));
                item.append(typeBadge(version.file, { small: true }), text, fileLink(version));
                list.append(item);
            });
            container.replaceChildren(chain.length ? list : el('p', 'dossier-doc__versions-status', 'Nenhuma versão anterior encontrada.'));
        } catch (error) {
            historyCache.delete(document_.qualificationId);
            const retry = el('button', 'btn btn--secondary btn--sm', 'Tentar novamente');
            retry.type = 'button';
            retry.addEventListener('click', () => loadVersions(document_, container));
            const message = el('p', 'dossier-doc__versions-status is-error', error.message);
            container.replaceChildren(message, retry);
        }
    }

    /* Aba Qualificações */

    function renderQualificationsPanel(current) {
        const panel = panels.qualifications;
        if (!current.qualifications.length) {
            const empty = el('div', 'empty dossier-empty');
            const icon = el('span', 'empty__icon');
            icon.append(iconNode('check'));
            empty.append(icon, el('p', 'empty__title', 'Nenhuma ficha de qualificação'),
                el('p', 'empty__text', 'Use "Nova ficha de qualificação" para registrar a primeira avaliação.'));
            panel.replaceChildren(empty);
            return;
        }

        const timeline = el('ol', 'dossier-timeline');
        current.qualifications.forEach((qualification, position) => {
            const item = el('li', `dossier-qual${position === 0 ? ' is-current' : ''}`);
            if (qualification.id === view.highlightQualificationId) item.classList.add('is-new');
            const marker = el('span', `dossier-qual__marker dossier-qual__marker--${resultTone(qualification)}`);
            marker.setAttribute('aria-hidden', 'true');

            const card = el('article', 'dossier-qual__card');
            const head = el('div', 'dossier-qual__head');
            head.append(el('h3', 'dossier-qual__title', `Qualificação de ${formatDay(qualification.qualificationDate)}`), resultBadge(qualification));
            if (position === 0) head.append(el('span', 'badge badge--plain badge--outline', 'Vigente'));
            card.append(head);

            const documentsCount = current.documents.filter((document_) => document_.qualificationId === qualification.id).length;
            const facts = el('dl', 'dossier-qual__facts');
            [
                ['Preenchida por', `${qualification.filledByName}, ${qualification.filledByPosition}`],
                ['Data do preenchimento', formatDay(qualification.filledAt)],
                ['Qualificada por', [qualification.qualifiedByName, qualification.sectorName].filter(Boolean).join(', ')],
                ['Documentos vigentes', intFormat.format(documentsCount)],
            ].forEach(([label, value]) => {
                const row = el('div');
                row.append(el('dt', null, label), el('dd', null, value || EMPTY));
                facts.append(row);
            });
            card.append(facts);

            [['Observação do resultado', qualification.resultNotes], ['Parecer da diretoria', qualification.boardApprovalNotes]]
                .filter(([, text]) => text)
                .forEach(([label, text]) => {
                    const note = el('div', 'dossier-qual__note');
                    note.append(el('p', 'dossier-qual__note-label', label), el('p', 'dossier-qual__note-text', text));
                    card.append(note);
                });

            item.append(marker, card);
            timeline.append(item);
        });
        view.highlightQualificationId = null;
        panel.replaceChildren(timeline);
    }

    /* Aba Dados */

    function renderDataPanel(current) {
        const { supplier } = current;
        const link = (href, text, external = false) => {
            const a = el('a', 'dossier-link', text);
            a.href = href;
            if (external) {
                a.target = '_blank';
                a.rel = 'noopener noreferrer';
            }
            return a;
        };
        const street = [supplier.street, supplier.number].filter(Boolean).join(', ');
        const website = supplier.website
            ? link(/^https?:\/\//i.test(supplier.website) ? supplier.website : `https://${supplier.website}`, supplier.website, true)
            : null;

        const sections = [
            {
                title: 'Identificação', items: [
                    { label: 'Razão social', value: supplier.corporateName, full: true },
                    { label: 'Nome fantasia', value: supplier.tradeName },
                    { label: 'CNPJ', value: formatCnpj(supplier.cnpj), mono: true },
                    { label: 'Inscrição estadual', value: supplier.stateRegistration, mono: true },
                    { label: 'Fornecimento', value: supplier.supplyCategoryName },
                    { label: 'Descrição do fornecimento', value: supplier.productDescription, full: true, long: true },
                ],
            },
            {
                title: 'Contato', items: [
                    { label: 'Nome do contato', value: supplier.contactName, full: true },
                    { label: 'Telefone', value: supplier.phone ? link(`tel:+55${onlyDigits(supplier.phone)}`, formatPhone(supplier.phone)) : null },
                    { label: 'E-mail', value: supplier.email ? link(`mailto:${supplier.email}`, supplier.email) : null },
                    { label: 'Site', value: website, full: true },
                ],
            },
            {
                title: 'Endereço', items: [
                    { label: 'Logradouro', value: [street, supplier.complement].filter(Boolean).join(' - '), full: true },
                    { label: 'Bairro', value: supplier.neighborhood },
                    { label: 'Cidade', value: [supplier.city, supplier.state].filter(Boolean).join('/') },
                    { label: 'CEP', value: supplier.zipCode ? formatZip(supplier.zipCode) : null, mono: true },
                ],
            },
            {
                title: 'Dados bancários', items: [
                    { label: 'Banco', value: supplier.bankName, full: true },
                    { label: 'Agência', value: supplier.agency, mono: true },
                    { label: 'Conta', value: supplier.account, mono: true },
                ],
            },
            {
                title: 'Registro', full: true, items: [
                    { label: 'Cadastrado', value: [formatDateTime(supplier.createdAt), supplier.insertedByName && `por ${supplier.insertedByName}`].filter(Boolean).join(' ') },
                    { label: 'Última alteração', value: supplier.updatedAt ? [formatDateTime(supplier.updatedAt), supplier.updatedByName && `por ${supplier.updatedByName}`].filter(Boolean).join(' ') : null },
                ],
            },
        ];

        const grid = el('div', 'dossier-data');
        sections.forEach((section) => {
            const box = el('section', `detail-section${section.full ? ' detail-section--full' : ''}`);
            box.append(el('h3', 'detail-section__title', section.title));
            const list = el('dl', 'detail-list');
            section.items.forEach((item) => {
                const row = el('div', item.full ? 'is-full' : null);
                const dd = el('dd');
                if (item.value instanceof Node) dd.append(item.value);
                else if (item.value) dd.textContent = item.value;
                else {
                    dd.textContent = 'Não informado';
                    dd.classList.add('is-empty');
                }
                if (item.mono) dd.classList.add('is-mono');
                if (item.long && item.value) dd.classList.add('is-long');
                row.append(el('dt', null, item.label), dd);
                list.append(row);
            });
            box.append(list);
            grid.append(box);
        });
        panels.data.replaceChildren(grid);
    }

    /* Formulários */

    function formHead(title, text) {
        const head = el('header', 'dossier-form__head');
        head.append(el('h3', 'dossier-form__title', title), el('p', 'dossier-form__text', text));
        return head;
    }

    // Marca um campo do mountFormFields como obrigatório (ou não) sem remontar o formulário
    function markRequired(name, required) {
        const label = form.querySelector(`[data-field="${name}"] .field__label`);
        if (!label) return;
        label.querySelector('.field__optional')?.remove();
        label.querySelector('.field__required')?.remove();
        label.append(' ', required ? requiredStar() : el('span', 'field__optional', '(opcional)'));
    }

    function requiredStar() {
        const star = el('span', 'field__required', '*');
        star.setAttribute('aria-hidden', 'true');
        return star;
    }

    function uploadProgress(fraction) {
        submit.lastElementChild.textContent = fraction < 1 ? `Enviando ${Math.round(fraction * 100)}%` : 'Salvando...';
    }

    function documentPayloadForm(payload, file) {
        const formData = new FormData();
        formData.append('data', new Blob([JSON.stringify(payload)], { type: 'application/json' }));
        formData.append('file', file, file.name);
        return formData;
    }

    // Depois de gravar: recarrega fichas e documentos, volta à aba e destaca o que mudou
    async function afterSave({ tab, message, documentId = null, qualificationId = null }) {
        await loadData(['qualifications', 'documents']);
        view.highlightDocId = documentId;
        view.highlightQualificationId = qualificationId;
        closeForm(tab);
        renderAll();
        toast(message);
        flashRow(supplierId);
    }

    function buildDocumentForm(current) {
        const qualification = current.current;
        const picker = createFilePicker(form);
        const controller = mountFormFields(form, {
            alert,
            fields: [
                { name: 'name', label: 'Nome do documento', required: true, maxLength: 255, placeholder: 'Ex.: Alvará de funcionamento', autocomplete: 'off' },
                { name: 'description', label: 'Descrição', required: true, maxLength: 255, placeholder: 'Ex.: Alvará municipal da sede', autocomplete: 'off' },
                {
                    name: 'hasExpiry', label: 'Validade', type: 'select', required: true, placeholder: 'Selecione',
                    options: [{ value: 'true', label: 'Tem data de validade' }, { value: 'false', label: 'Sem validade' }],
                },
                { name: 'expiryDate', label: 'Válido até', type: 'date' },
                {
                    name: 'isConformity', label: 'Situação', type: 'select', required: true, placeholder: 'Selecione',
                    options: [{ value: 'true', label: 'Conforme' }, { value: 'false', label: 'Não conforme' }],
                },
                { name: 'notes', label: 'Observação', type: 'textarea', rows: 2, full: true },
            ],
            values: { hasExpiry: 'true', isConformity: 'true' },
        });
        formPanel.replaceChildren(
            formHead('Adicionar documento', `O documento entra na ficha vigente, de ${formatDay(qualification.qualificationDate)}.`),
            picker.element,
            controller.grid,
        );

        const expiryField = form.querySelector('[data-field="expiryDate"]');
        const syncExpiry = () => {
            const has = form.elements.hasExpiry.value === 'true';
            expiryField.hidden = !has;
            if (!has) setFieldError(form, 'expiryDate', null);
        };
        markRequired('expiryDate', true);
        form.elements.hasExpiry.addEventListener('change', syncExpiry);
        syncExpiry();

        // Nome sugerido pelo arquivo, sem sobrescrever o que já foi digitado
        picker.onChange((file) => {
            const name = form.elements.name;
            if (file && !name.value.trim()) name.value = file.name.replace(/\.[^.]+$/, '').replace(/_+/g, ' ').trim().slice(0, 255);
        });

        return {
            submitLabel: 'Adicionar documento',
            busyLabel: 'Enviando 0%',
            focus: () => picker.focus(),
            async submit() {
                const data = controller.collect();
                const file = picker.validate();
                if (!data || !file) return;
                const hasExpiry = data.hasExpiry === 'true';
                if (hasExpiry && !data.expiryDate) {
                    controller.showError(new ApiError(400, 'Revise os campos destacados.', { expiryDate: 'Informe a data de validade.' }));
                    return;
                }
                const payload = {
                    name: data.name,
                    description: data.description,
                    hasExpiry,
                    expiryDate: hasExpiry ? data.expiryDate : null,
                    isConformity: data.isConformity === 'true',
                    notes: data.notes,
                };
                setSaving(true);
                try {
                    const created = await api.upload(`api/supplier-qualifications/${qualification.id}/documents`,
                        documentPayloadForm(payload, file), { onProgress: uploadProgress });
                    historyCache.delete(qualification.id);
                    setSaving(false);
                    await afterSave({ tab: 'documents', message: `Documento ${created.name} adicionado.`, documentId: created.id });
                } catch (error) {
                    setSaving(false);
                    showSubmitError(controller, picker, error);
                }
            },
        };
    }

    function buildRenewForm(current, target) {
        const picker = createFilePicker(form);
        const minDate = toIso(new Date(fromIso(target.expiryDate).getTime() + 24 * 60 * 60 * 1000));
        const controller = mountFormFields(form, {
            alert,
            fields: [
                {
                    name: 'expiryDate', label: 'Nova validade', type: 'date', required: true,
                    validate: (value) => (value > target.expiryDate ? null : `A nova validade deve ser posterior a ${formatDay(target.expiryDate)}.`),
                },
                {
                    name: 'isConformity', label: 'Situação', type: 'select', required: true, placeholder: 'Selecione',
                    options: [{ value: 'true', label: 'Conforme' }, { value: 'false', label: 'Não conforme' }],
                },
                { name: 'notes', label: 'Observação', type: 'textarea', rows: 2, full: true },
            ],
            values: { isConformity: 'true' },
        });

        // O documento que está sendo renovado, para não haver dúvida de qual é
        const renewing = el('div', 'dossier-renewing');
        const text = el('div', 'dossier-renewing__text');
        text.append(el('span', 'dossier-renewing__name', target.name), el('span', 'dossier-renewing__meta', target.description));
        renewing.append(typeBadge(target.file), text, documentChip(target), fileLink(target));

        formPanel.replaceChildren(
            formHead('Renovar documento', 'Nome e descrição continuam os mesmos. A versão atual fica guardada nas versões anteriores.'),
            renewing,
            picker.element,
            controller.grid,
        );
        // Só no seletor de data: a validação mostra a mensagem com a validade atual
        form.elements.expiryDate.min = minDate;

        return {
            submitLabel: 'Renovar documento',
            busyLabel: 'Enviando 0%',
            focus: () => form.elements.expiryDate.focus(),
            async submit() {
                const data = controller.collect();
                const file = picker.validate();
                if (!data || !file) return;
                const payload = { expiryDate: data.expiryDate, isConformity: data.isConformity === 'true', notes: data.notes };
                setSaving(true);
                try {
                    const renewed = await api.upload(`api/supplier-qualifications/${target.qualificationId}/documents/${target.id}/renew`,
                        documentPayloadForm(payload, file), { onProgress: uploadProgress });
                    historyCache.delete(target.qualificationId);
                    view.openVersions.add(renewed.id);
                    setSaving(false);
                    await afterSave({ tab: 'documents', message: `${renewed.name} renovado até ${formatDay(renewed.expiryDate)}.`, documentId: renewed.id });
                } catch (error) {
                    setSaving(false);
                    // A regra da nova validade vem do backend sem campo: ela pertence ao campo de data
                    if (!Object.keys(error.fields ?? {}).length && /validade/i.test(error.message ?? '')) {
                        controller.showError(new ApiError(error.status, error.message, { expiryDate: error.message }));
                        return;
                    }
                    showSubmitError(controller, picker, error);
                }
            },
        };
    }

    function buildQualificationForm(current) {
        const results = activeResults();
        const previous = current.current;
        const controller = mountFormFields(form, {
            alert,
            fields: [
                { name: 'filledByName', label: 'Preenchida por', required: true, maxLength: 150, placeholder: 'Responsável no fornecedor', autocomplete: 'off' },
                { name: 'filledByPosition', label: 'Cargo', required: true, maxLength: 100, autocomplete: 'off' },
                { name: 'filledAt', label: 'Data do preenchimento', type: 'date', required: true, max: todayIso(), maxMessage: 'A data do preenchimento não pode ser futura.' },
                { name: 'qualificationDate', label: 'Data da qualificação', type: 'date', required: true },
                {
                    name: 'resultId', label: 'Resultado', type: 'select', required: true, valueType: 'number', full: true,
                    placeholder: 'Selecione o resultado', options: results.map((row) => ({ value: row.id, label: row.name })),
                },
                { name: 'resultNotes', label: 'Observação do resultado', type: 'textarea', rows: 3, full: true, help: 'Obrigatória quando o resultado não é Aprovado.' },
                { name: 'boardApprovalNotes', label: 'Parecer da diretoria', type: 'textarea', rows: 3, full: true },
            ],
            // Quem preencheu costuma ser o mesmo da ficha anterior; as datas começam em hoje
            values: {
                filledByName: previous?.filledByName,
                filledByPosition: previous?.filledByPosition,
                filledAt: todayIso(),
                qualificationDate: todayIso(),
            },
        });
        formPanel.replaceChildren(
            formHead('Nova ficha de qualificação',
                previous
                    ? `A nova ficha passa a ser a vigente se a data da qualificação for a mais recente. A atual é de ${formatDay(previous.qualificationDate)}.`
                    : 'Esta será a primeira ficha de qualificação do fornecedor.'),
            controller.grid,
        );

        const syncNotes = () => {
            const value = Number(form.elements.resultId.value) || null;
            markRequired('resultNotes', value !== null && value !== APPROVED_RESULT_ID);
        };
        form.elements.resultId.addEventListener('change', syncNotes);
        syncNotes();

        return {
            submitLabel: 'Registrar ficha',
            busyLabel: 'Registrando...',
            focus: () => form.elements.filledByName.focus(),
            async submit() {
                const data = controller.collect();
                if (!data) return;
                if (data.resultId !== APPROVED_RESULT_ID && !data.resultNotes) {
                    controller.showError(new ApiError(400, 'Revise os campos destacados.', {
                        resultNotes: 'Explique o resultado quando ele não for Aprovado.',
                    }));
                    return;
                }
                setSaving(true);
                try {
                    const created = await api.post('api/supplier-qualifications', { ...data, supplierId });
                    setSaving(false);
                    await afterSave({ tab: 'qualifications', message: `Ficha de qualificação de ${formatDay(created.qualificationDate)} registrada.`, qualificationId: created.id });
                } catch (error) {
                    setSaving(false);
                    if (!Object.keys(error.fields ?? {}).length && /observa[cç][aã]o do resultado/i.test(error.message ?? '')) {
                        controller.showError(new ApiError(error.status, error.message, { resultNotes: error.message }));
                        return;
                    }
                    controller.showError(error);
                }
            },
        };
    }

    function showSubmitError(controller, picker, error) {
        if (error.status === 413) {
            showAlert('O arquivo passou do limite de envio. Use um arquivo de até 8 MB.');
            return;
        }
        // Erros do arquivo (tipo, vazio, tamanho) vão para a área do arquivo
        if (!Object.keys(error.fields ?? {}).length && /arquivo/i.test(error.message ?? '')) {
            picker.setError(error.message);
            return;
        }
        controller.showError(error);
    }
}

/* Área de arquivo (adicionar e renovar) ------------------------------------ */

function fileError(file) {
    if (!fileKind(file)) return 'Tipo de arquivo não aceito. Use PDF, JPG, PNG, Word ou Excel.';
    if (file.size === 0) return 'O arquivo está vazio.';
    if (file.size > MAX_FILE_BYTES) return `O arquivo tem ${formatSize(file.size)}; o limite é 8 MB.`;
    return null;
}

/**
 * Campo de arquivo único com arrastar e soltar, no visual da tela de cadastro
 * (.doc-drop vira .doc-chip). Fica num [data-field="file"] para setFieldError.
 */
function createFilePicker(form) {
    let file = null;
    let listener = null;

    const field = el('div', 'field field--full doc-file dossier-file');
    field.dataset.field = 'file';

    const label = el('p', 'field__label', 'Arquivo');
    label.append(' ');
    const star = el('span', 'field__required', '*');
    star.setAttribute('aria-hidden', 'true');
    label.append(star);

    const input = el('input');
    input.type = 'file';
    input.hidden = true;
    input.accept = ACCEPT;

    const drop = el('button', 'doc-drop');
    drop.type = 'button';
    const dropIcon = el('span', 'doc-drop__icon');
    dropIcon.setAttribute('aria-hidden', 'true');
    dropIcon.append(iconNode('upload'));
    const dropText = el('span', 'doc-drop__text');
    const title = el('span', 'doc-drop__title', 'Arraste o arquivo aqui ou ');
    title.append(el('span', 'doc-drop__link', 'escolha no computador'));
    dropText.append(title, el('span', 'doc-drop__hint', 'PDF, JPG, PNG, Word ou Excel, até 8 MB'));
    drop.append(dropIcon, dropText);

    const chip = el('div', 'doc-chip');
    chip.hidden = true;
    const type = el('span', 'doc-type');
    const meta = el('span', 'doc-chip__meta');
    const name = el('span', 'doc-chip__name');
    const size = el('span', 'doc-chip__size');
    meta.append(name, size);
    const replace = el('button', 'btn btn--secondary btn--sm', 'Trocar');
    replace.type = 'button';
    const clear = el('button', 'icon-btn icon-btn--danger');
    clear.type = 'button';
    clear.setAttribute('aria-label', 'Remover arquivo');
    clear.dataset.tooltip = 'Remover arquivo';
    clear.append(iconNode('close'));
    chip.append(type, meta, replace, clear);

    const error = el('p', 'field__error');
    error.dataset.fieldError = '';
    error.hidden = true;

    field.append(label, input, drop, chip, error);

    const set = (next) => {
        if (next) {
            const message = fileError(next);
            if (message) {
                setFieldError(form, 'file', message);
                return;
            }
        }
        file = next;
        setFieldError(form, 'file', null);
        drop.hidden = Boolean(file);
        chip.hidden = !file;
        if (file) {
            const kind = fileKind(file);
            type.textContent = kind.label;
            type.className = `doc-type doc-type--${kind.tone}`;
            name.textContent = file.name;
            name.title = file.name;
            size.textContent = formatSize(file.size);
        }
        listener?.(file);
    };

    drop.addEventListener('click', () => input.click());
    replace.addEventListener('click', () => input.click());
    clear.addEventListener('click', () => {
        set(null);
        drop.focus();
    });
    input.addEventListener('change', () => {
        if (input.files.length) set(input.files[0]);
        input.value = '';
    });

    let depth = 0;
    field.addEventListener('dragenter', (event) => {
        if (!hasFiles(event)) return;
        depth++;
        field.classList.add('is-drop-target');
    });
    field.addEventListener('dragleave', (event) => {
        if (!hasFiles(event)) return;
        depth = Math.max(0, depth - 1);
        if (!depth) field.classList.remove('is-drop-target');
    });
    field.addEventListener('dragover', (event) => {
        if (!hasFiles(event)) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = 'copy';
    });
    field.addEventListener('drop', (event) => {
        if (!hasFiles(event)) return;
        event.preventDefault();
        depth = 0;
        field.classList.remove('is-drop-target');
        if (event.dataTransfer.files.length > 1) toast('Solte um arquivo por vez: só o primeiro foi usado.', { type: 'danger' });
        if (event.dataTransfer.files.length) set(event.dataTransfer.files[0]);
    });

    return {
        element: field,
        focus: () => (file ? replace : drop).focus(),
        onChange: (callback) => { listener = callback; },
        setError: (message) => {
            setFieldError(form, 'file', message);
            (file ? replace : drop).focus();
        },
        // Devolve o arquivo ou marca o erro e devolve null
        validate: () => {
            if (file) return file;
            setFieldError(form, 'file', 'Anexe o arquivo do documento.');
            return null;
        },
    };
}
