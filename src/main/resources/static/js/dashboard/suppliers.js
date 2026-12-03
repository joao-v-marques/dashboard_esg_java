/* ==========================================================================
   suppliers.js — tema Fornecedores do Dashboard.

   Sem endpoint agregado: busca fornecedores, fichas de qualificação,
   documentos vigentes, categorias e resultados uma vez, na primeira abertura
   da aba, e calcula tudo no cliente. Trocar a categoria só recalcula.
   É um retrato do momento (não há filtro de período); a base de todos os
   indicadores são os fornecedores ativos.

   Regras (as mesmas de Controlar Fornecedores, em supplier-format.js):
   - ficha vigente: a de qualificationDate mais recente do fornecedor;
   - homologado: ficha vigente Aprovado ou Aprovado com restrição;
   - documentação válida: ao menos 1 documento vigente, nenhum vencido e
     nenhum marcado como não conforme (vencer em breve ainda é válido);
   - local: cidade e UF do cadastro iguais a LOCAL_CITY (sem acento/caixa).
   ========================================================================== */

import { api, url } from '../api.js';
import { ICONS } from '../icons.js';
import { normalize } from '../ui.js';
import { percentFormat, intFormat, toIso, formatDay, monthLabel } from '../format.js';
import { resultTone, supplierDocHealth, compareDocuments, daysUntil, docStatusText } from '../suppliers/supplier-format.js';
import { donut, stackedColumns, hbars, tipContent } from './charts.js';

// Município da cooperativa: fornecedor com endereço nele conta como local
const LOCAL_CITY = { city: 'São Sebastião do Paraíso', state: 'MG' };
const LOCAL_LABEL = `${LOCAL_CITY.city}/${LOCAL_CITY.state}`;

// Janela da régua de vencimentos e quantos documentos a lista mostra
const HORIZON_DAYS = 90;
const TOP_URGENT = 6;
const FLOW_MONTHS = 12;

// Cor de cada tom de resultado (paleta de gráficos, validada para daltonismo em claro e escuro)
const TONE_COLORS = { approved: 'var(--color-chart-3)', restricted: 'var(--color-chart-4)', rejected: 'var(--color-chart-2)' };
const COLOR_NONE = 'var(--color-text-faint)';
const COLOR_HOMOLOGATED = TONE_COLORS.approved;
const COLOR_NOT_HOMOLOGATED = COLOR_NONE;

const HOMOLOGATED_TONES = new Set(['approved', 'restricted']);

const filtersEl = document.querySelector('[data-supplier-filters]');
const categorySelect = document.querySelector('[data-supplier-category]');
const kpisEl = document.querySelector('[data-supplier-kpis]');
const gridEl = document.querySelector('[data-supplier-grid]');
const resultChart = document.querySelector('[data-supplier-chart="result"]');
const resultLegend = document.querySelector('[data-supplier-result-legend]');
const resultSubtitle = document.querySelector('[data-supplier-result-subtitle]');
const flowChart = document.querySelector('[data-supplier-chart="flow"]');
const flowLegend = document.querySelector('[data-supplier-flow-legend]');
const flowSubtitle = document.querySelector('[data-supplier-flow-subtitle]');
const categoriesBody = document.querySelector('[data-supplier-categories]');
const categoriesLegend = document.querySelector('[data-supplier-category-legend]');
const categoriesSubtitle = document.querySelector('[data-supplier-category-subtitle]');
const expiryBody = document.querySelector('[data-supplier-expiry]');
const expirySubtitle = document.querySelector('[data-supplier-expiry-subtitle]');

const state = {
    status: 'idle',
    error: null,
    entries: [],
    qualifications: [],
    categories: [],
    results: [],
    category: '',
};

filtersEl.addEventListener('submit', (event) => event.preventDefault());
categorySelect.addEventListener('change', () => {
    state.category = categorySelect.value;
    categorySelect.classList.toggle('is-set', state.category !== '');
    render();
});

// Chamado pelo dashboard.js sempre que a aba Fornecedores é selecionada
export function showSuppliers() {
    if (state.status === 'idle') load();
    else render(); // os gráficos precisam medir o container visível
}

/* Dados -------------------------------------------------------------------- */

async function load() {
    state.status = 'loading';
    render();
    try {
        const [suppliers, qualifications, documents, categories, results] = await Promise.all([
            api.get('api/suppliers'),
            api.get('api/supplier-qualifications'),
            api.get('api/supplier-qualifications/documents'),
            api.get('api/supply-categories'),
            api.get('api/qualification-results'),
        ]);
        state.qualifications = qualifications ?? [];
        state.entries = buildEntries(suppliers ?? [], state.qualifications, documents ?? []);
        state.categories = [...(categories ?? [])].sort((a, b) => String(a.name).localeCompare(String(b.name), 'pt-BR'));
        state.results = [...(results ?? [])].sort((a, b) => a.id - b.id);
        fillCategories();
        state.status = 'ready';
    } catch (error) {
        state.status = 'error';
        state.error = error.message;
    }
    render();
}

const isActive = (supplier) => (supplier.isActive ?? supplier.active) !== false;
const supplierName = (supplier) => supplier.tradeName || supplier.corporateName;

function byQualificationDateDesc(a, b) {
    return String(b.qualificationDate).localeCompare(String(a.qualificationDate)) || b.id - a.id;
}

// Fornecedor ativo + ficha vigente + documentos vigentes de todas as fichas dele, já classificado
function buildEntries(suppliers, qualifications, documents) {
    const qualificationsBySupplier = new Map();
    const supplierOfQualification = new Map();
    qualifications.forEach((qualification) => {
        supplierOfQualification.set(qualification.id, qualification.supplierId);
        if (!qualificationsBySupplier.has(qualification.supplierId)) qualificationsBySupplier.set(qualification.supplierId, []);
        qualificationsBySupplier.get(qualification.supplierId).push(qualification);
    });

    const documentsBySupplier = new Map();
    documents.forEach((document_) => {
        const supplierId = supplierOfQualification.get(document_.qualificationId);
        if (supplierId === undefined) return;
        if (!documentsBySupplier.has(supplierId)) documentsBySupplier.set(supplierId, []);
        documentsBySupplier.get(supplierId).push(document_);
    });

    const localCity = normalize(LOCAL_CITY.city).trim();
    return suppliers.filter(isActive).map((supplier) => {
        const current = (qualificationsBySupplier.get(supplier.id) ?? []).sort(byQualificationDateDesc)[0] ?? null;
        const docs = documentsBySupplier.get(supplier.id) ?? [];
        const health = supplierDocHealth(docs);
        const nonConforming = docs.filter((document_) => document_.isConformity === false).length;
        const tone = current ? resultTone(current) : 'none';
        return {
            supplier,
            current,
            tone,
            documents: docs,
            nonConforming,
            homologated: HOMOLOGATED_TONES.has(tone),
            docValid: docs.length > 0 && health.counts.expired === 0 && nonConforming === 0,
            local: normalize(supplier.city).trim() === localCity && String(supplier.state ?? '').toUpperCase() === LOCAL_CITY.state,
        };
    });
}

// Categorias ativas, mais as inativas que ainda têm fornecedor ativo
function fillCategories() {
    const used = new Set(state.entries.map((entry) => entry.supplier.supplyCategoryId));
    categorySelect.querySelectorAll('option:not([value=""])').forEach((option) => option.remove());
    state.categories
        .filter((category) => category.isActive !== false || used.has(category.id))
        .forEach((category) => {
            const option = el('option', null, category.name);
            option.value = String(category.id);
            categorySelect.append(option);
        });
    categorySelect.value = state.category;
}

/* Agregação ---------------------------------------------------------------- */

function filteredEntries() {
    const categoryId = state.category ? Number(state.category) : null;
    return state.entries.filter((entry) => !categoryId || entry.supplier.supplyCategoryId === categoryId);
}

const share = (part, total) => (total > 0 ? part / total : null);
const count = (rows, predicate) => rows.filter(predicate).length;

function lastMonthKeys(months) {
    const today = new Date();
    return Array.from({ length: months }, (_, i) => toIso(new Date(today.getFullYear(), today.getMonth() - (months - 1 - i), 1)).slice(0, 7));
}

/* Renderização ------------------------------------------------------------- */

function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = text;
    return node;
}

function icon(name) {
    const wrap = document.createElement('span');
    wrap.innerHTML = ICONS[name] ?? '';
    return wrap.firstElementChild;
}

const supplierWord = (n) => (n === 1 ? 'fornecedor' : 'fornecedores');
const documentWord = (n) => (n === 1 ? 'documento' : 'documentos');

function render() {
    filtersEl.querySelectorAll('select').forEach((control) => { control.disabled = state.status !== 'ready'; });

    if (state.status === 'loading') return renderLoading();
    if (state.status === 'error') return renderError();
    if (state.status !== 'ready') return;

    gridEl.hidden = false;
    gridEl.parentElement.querySelector('[data-dash-error]')?.remove();

    const rows = filteredEntries();
    renderKpis(rows);
    renderResults(rows);
    renderFlow(rows);
    renderCategories(rows);
    renderExpiry(rows);
}

function renderLoading() {
    gridEl.hidden = false;
    gridEl.parentElement.querySelector('[data-dash-error]')?.remove();
    kpisEl.replaceChildren(...Array.from({ length: 5 }, () => {
        const card = el('article', 'card stat');
        const label = el('span', 'skeleton skeleton--line skeleton--sm');
        label.style.width = '60%';
        const value = el('span', 'skeleton skeleton--line');
        value.style.cssText = 'width: 40%; height: 22px; margin: 8px 0 6px;';
        const foot = el('span', 'skeleton skeleton--line skeleton--sm');
        foot.style.width = '50%';
        card.append(label, value, foot);
        return card;
    }));
    [resultChart, flowChart].forEach((chart) => { chart.chartDraw = null; });
    [resultLegend, flowLegend, categoriesLegend].forEach((legend) => legend.replaceChildren());
    [resultChart, flowChart, categoriesBody, expiryBody].forEach((body) => body.replaceChildren(el('div', 'skeleton chart-skeleton')));
}

function renderError() {
    kpisEl.replaceChildren();
    gridEl.hidden = true;
    const panel = gridEl.parentElement;
    panel.querySelector('[data-dash-error]')?.remove();

    const box = el('div', 'card empty empty--error');
    box.dataset.dashError = '';
    const badge = el('span', 'empty__icon');
    badge.append(icon('alert'));
    const retry = el('button', 'btn btn--secondary btn--sm');
    retry.type = 'button';
    retry.append(icon('refresh'), el('span', null, 'Tentar novamente'));
    retry.addEventListener('click', load);
    box.append(badge, el('p', 'empty__title', 'Não foi possível carregar os indicadores de fornecedores'), el('p', 'empty__text', state.error), retry);
    panel.append(box);
}

function emptyState(text, { register = false } = {}) {
    const box = el('div', 'empty');
    const badge = el('span', 'empty__icon');
    badge.append(icon('inbox'));
    box.append(badge, el('p', 'empty__text', text));
    if (register) {
        const link = el('a', 'btn btn--secondary btn--sm');
        link.href = url('suppliers/register');
        link.append(icon('plus'), el('span', null, 'Cadastrar fornecedor'));
        box.append(link);
    }
    return box;
}

/* KPIs */

function statCard({ label, iconName, tone, value, unit, title }) {
    const node = el('article', `card stat${tone ? ` stat--${tone}` : ''}`);
    const head = el('div', 'stat__head');
    const badge = el('span', 'stat__icon');
    badge.append(icon(iconName));
    head.append(el('p', 'stat__label', label), badge);
    const valueEl = el('p', 'stat__value', value);
    if (unit) valueEl.append(el('span', 'stat__unit', unit));
    node.append(head, valueEl);
    if (title) node.title = title;
    return node;
}

function meter(rate, label) {
    const bar = el('div', 'meter');
    bar.setAttribute('role', 'img');
    bar.setAttribute('aria-label', label);
    const fill = el('span', 'meter__fill');
    fill.style.width = `${((rate ?? 0) * 100).toFixed(1)}%`;
    bar.append(fill);
    return bar;
}

// Card de percentual: valor, medidor e "x de y fornecedores" no rodapé
function rateCard({ label, iconName, part, total, title, foot }) {
    const rate = share(part, total);
    const pct = rate === null ? '–' : percentFormat.format(rate);
    const card = statCard({ label, iconName, value: pct, title });
    card.append(
        meter(rate, rate === null ? `${label}: sem fornecedores` : `${label}: ${pct}`),
        el('p', 'stat__foot', foot ?? (total > 0 ? `${intFormat.format(part)} de ${intFormat.format(total)} ${supplierWord(total)}` : 'Nenhum fornecedor ativo')),
    );
    return card;
}

function renderKpis(rows) {
    const total = rows.length;
    const withoutQualification = count(rows, (entry) => !entry.current);
    const homologated = count(rows, (entry) => entry.homologated);
    const restricted = count(rows, (entry) => entry.tone === 'restricted');
    const docValid = count(rows, (entry) => entry.docValid);
    const local = count(rows, (entry) => entry.local);
    const nonConformingDocs = rows.reduce((sum, entry) => sum + entry.nonConforming, 0);
    const nonConformingSuppliers = count(rows, (entry) => entry.nonConforming > 0);

    const totalCard = statCard({
        label: 'Fornecedores ativos', iconName: 'truck', tone: 'accent', value: intFormat.format(total),
        title: 'Fornecedores ativos no cadastro (base de todos os indicadores da aba)',
    });
    totalCard.append(el('p', 'stat__foot', withoutQualification > 0
        ? `${intFormat.format(withoutQualification)} sem ficha de qualificação`
        : (total > 0 ? 'Todos com ficha de qualificação' : 'Nenhum fornecedor ativo')));

    const homologatedCard = rateCard({
        label: 'Homologados', iconName: 'check', part: homologated, total,
        title: 'Ficha vigente (a mais recente) com resultado Aprovado ou Aprovado com restrição',
        foot: total > 0
            ? `${intFormat.format(homologated)} de ${intFormat.format(total)}${restricted > 0 ? ` · ${intFormat.format(restricted)} com restrição` : ''}`
            : 'Nenhum fornecedor ativo',
    });

    const docCard = rateCard({
        label: 'Documentação válida', iconName: 'file', part: docValid, total,
        title: 'Ao menos 1 documento vigente, nenhum vencido e nenhum não conforme (vencer em breve ainda conta como válido)',
    });

    const localCard = rateCard({
        label: 'Fornecedores locais', iconName: 'building', part: local, total,
        title: `Endereço do cadastro em ${LOCAL_LABEL}`,
        foot: total > 0 ? `${intFormat.format(local)} de ${intFormat.format(total)} no município` : 'Nenhum fornecedor ativo',
    });

    const nonConformingCard = statCard({
        label: 'Documentos não conformes', iconName: 'fileAlert', tone: nonConformingDocs > 0 ? 'danger' : null,
        value: intFormat.format(nonConformingDocs),
        title: 'Documentos vigentes marcados como "não está conforme" na análise',
    });
    const ncFoot = el('p', 'stat__foot');
    if (nonConformingDocs > 0) ncFoot.append(icon('alert'), `Em ${intFormat.format(nonConformingSuppliers)} ${supplierWord(nonConformingSuppliers)}`);
    else ncFoot.append('Todos conformes');
    nonConformingCard.append(ncFoot);

    kpisEl.replaceChildren(totalCard, homologatedCard, docCard, localCard, nonConformingCard);
}

/* Resultado da ficha vigente: rosca */

function resultColor(result) {
    return TONE_COLORS[resultTone(result)] ?? COLOR_NONE;
}

function renderResults(rows) {
    const total = rows.length;
    resultSubtitle.textContent = `${intFormat.format(total)} ${supplierWord(total)} ${total === 1 ? 'ativo' : 'ativos'}, pela qualificação mais recente`;

    if (total === 0) {
        resultChart.chartDraw = null;
        resultChart.replaceChildren(emptyState('Nenhum fornecedor ativo', { register: true }));
        resultLegend.replaceChildren();
        return;
    }

    const byResult = new Map();
    rows.forEach((entry) => {
        const key = entry.current ? entry.current.resultId : 'none';
        byResult.set(key, (byResult.get(key) ?? 0) + 1);
    });
    // Ordem dos resultados pelo id (Aprovado, com restrição, Reprovado); um resultado inativo só aparece se ainda for usado
    const slices = state.results
        .filter((result) => result.isActive !== false || byResult.has(result.id))
        .map((result) => ({ key: String(result.id), label: result.name, color: resultColor(result), value: byResult.get(result.id) ?? 0 }));
    slices.push({ key: 'none', label: 'Sem ficha', color: COLOR_NONE, value: byResult.get('none') ?? 0 });

    const homologatedRate = share(count(rows, (entry) => entry.homologated), total);
    donut(resultChart, {
        slices,
        centerValue: percentFormat.format(homologatedRate),
        centerLabel: 'homologados',
        tooltip: (slice) => tipContent({
            title: slice.label,
            rows: [
                { color: slice.color, label: 'Fornecedores', value: intFormat.format(slice.value) },
                { label: '% dos ativos', value: percentFormat.format(slice.value / total), strong: true },
            ],
            note: slice.key === 'none' ? 'Nenhuma ficha de qualificação lançada' : null,
        }),
        describe: (slice) => `${slice.label}: ${intFormat.format(slice.value)} ${supplierWord(slice.value)}, ${percentFormat.format(slice.value / total)} dos ativos`,
    });

    resultLegend.replaceChildren(...slices.map((slice) => {
        const item = el('li', 'donut-legend__item');
        const swatch = el('span', 'swatch');
        swatch.style.background = slice.color;
        item.append(
            swatch,
            el('span', 'donut-legend__name', slice.label),
            el('span', 'donut-legend__pct', percentFormat.format(slice.value / total)),
            el('span', 'donut-legend__kg', `${intFormat.format(slice.value)} ${supplierWord(slice.value)}`),
        );
        return item;
    }));
}

/* Qualificações por mês: todas as fichas lançadas (não só a vigente), por resultado */

function renderFlow(rows) {
    const keys = lastMonthKeys(FLOW_MONTHS);
    const from = `${keys[0]}-01`;
    const supplierIds = new Set(rows.map((entry) => entry.supplier.id));
    const fichas = state.qualifications.filter((qualification) => supplierIds.has(qualification.supplierId)
        && qualification.qualificationDate >= from);

    const counts = new Map();
    fichas.forEach((qualification) => {
        const month = qualification.qualificationDate.slice(0, 7);
        const byResult = counts.get(month) ?? new Map();
        byResult.set(qualification.resultId, (byResult.get(qualification.resultId) ?? 0) + 1);
        counts.set(month, byResult);
    });

    const usedResults = new Set(fichas.map((qualification) => qualification.resultId));
    const series = state.results
        .filter((result) => result.isActive !== false || usedResults.has(result.id))
        .map((result) => ({ key: String(result.id), label: result.name, color: resultColor(result) }));

    const monthYear = (key) => `${monthLabel(key)}/${key.slice(0, 4)}`;
    flowSubtitle.textContent = `${intFormat.format(fichas.length)} ${fichas.length === 1 ? 'ficha lançada' : 'fichas lançadas'} de ${monthYear(keys[0])} a ${monthYear(keys[keys.length - 1])}, pela data da qualificação`;
    flowLegend.replaceChildren(...series.map((s) => {
        const item = el('li', 'legend__item');
        const swatch = el('span', 'swatch');
        swatch.style.background = s.color;
        item.append(swatch, s.label);
        return item;
    }));

    if (fichas.length === 0) {
        flowChart.chartDraw = null;
        flowChart.replaceChildren(emptyState(`Nenhuma ficha de qualificação nos últimos ${FLOW_MONTHS} meses`));
        return;
    }

    const valueOf = (month, resultKey) => counts.get(month)?.get(Number(resultKey)) ?? 0;
    const monthTotal = (month) => series.reduce((sum, s) => sum + valueOf(month, s.key), 0);
    const fichaWord = (n) => (n === 1 ? 'ficha' : 'fichas');

    stackedColumns(flowChart, {
        integer: true,
        categories: keys.map((key, index) => ({
            key,
            label: monthLabel(key),
            sublabel: index === 0 || key.endsWith('-01') ? key.slice(0, 4) : '',
        })),
        series,
        value: valueOf,
        formatValue: (n) => intFormat.format(n),
        tooltip: (index) => {
            const month = keys[index];
            const total = monthTotal(month);
            return tipContent({
                title: monthLabel(month, { long: true }),
                rows: [
                    ...series.map((s) => ({ color: s.color, label: s.label, value: intFormat.format(valueOf(month, s.key)) })),
                    { label: 'Total', value: `${intFormat.format(total)} ${fichaWord(total)}`, strong: true },
                ],
                note: total === 0 ? 'Nenhuma ficha no mês' : null,
            });
        },
        describe: (index) => {
            const month = keys[index];
            const parts = series.map((s) => `${s.label} ${intFormat.format(valueOf(month, s.key))}`);
            return `${monthLabel(month, { long: true })}: ${intFormat.format(monthTotal(month))} ${fichaWord(monthTotal(month))}; ${parts.join(', ')}`;
        },
    });
    flowChart.querySelector('svg')?.setAttribute('aria-label', `Qualificações por mês: ${intFormat.format(fichas.length)} ${fichaWord(fichas.length)} nos últimos ${FLOW_MONTHS} meses`);
}

/* Por categoria: homologados x não homologados */

function renderCategories(rows) {
    categoriesLegend.replaceChildren(...[[COLOR_HOMOLOGATED, 'Homologados'], [COLOR_NOT_HOMOLOGATED, 'Não homologados']].map(([color, label]) => {
        const item = el('li', 'legend__item');
        const swatch = el('span', 'swatch');
        swatch.style.background = color;
        item.append(swatch, label);
        return item;
    }));

    if (rows.length === 0) {
        categoriesSubtitle.textContent = 'Fornecedores ativos, homologados e não homologados';
        categoriesBody.replaceChildren(emptyState('Nenhum fornecedor ativo nesta categoria'));
        return;
    }

    const groups = new Map();
    rows.forEach((entry) => {
        const id = entry.supplier.supplyCategoryId;
        const group = groups.get(id) ?? { id, name: entry.supplier.supplyCategoryName ?? 'Sem categoria', total: 0, homologated: 0, docValid: 0, local: 0 };
        group.total += 1;
        if (entry.homologated) group.homologated += 1;
        if (entry.docValid) group.docValid += 1;
        if (entry.local) group.local += 1;
        groups.set(id, group);
    });

    const items = [...groups.values()]
        .sort((a, b) => b.total - a.total || a.name.localeCompare(b.name, 'pt-BR'))
        .map((group) => ({
            key: String(group.id),
            label: group.name,
            total: group.total,
            totalText: `${intFormat.format(group.total)} · ${percentFormat.format(group.homologated / group.total)} homolog.`,
            segments: [
                { key: 'hom', color: COLOR_HOMOLOGATED, value: group.homologated },
                { key: 'not', color: COLOR_NOT_HOMOLOGATED, value: group.total - group.homologated },
            ],
            group,
        }));

    categoriesSubtitle.textContent = `${intFormat.format(items.length)} ${items.length === 1 ? 'categoria' : 'categorias'} com fornecedor ativo, maior primeiro`;

    const chart = el('div');
    chart.setAttribute('role', 'group');
    chart.setAttribute('aria-label', `Fornecedores por categoria: ${items.map((row) => `${row.label} ${intFormat.format(row.total)}`).join('; ')}`);
    categoriesBody.replaceChildren(chart);
    hbars(chart, {
        rows: items,
        tooltip: (row) => tipContent({
            title: row.label,
            rows: [
                { color: COLOR_HOMOLOGATED, label: 'Homologados', value: `${intFormat.format(row.group.homologated)} · ${percentFormat.format(row.group.homologated / row.total)}` },
                { label: 'Documentação válida', value: `${intFormat.format(row.group.docValid)} · ${percentFormat.format(row.group.docValid / row.total)}` },
                { label: 'Locais', value: `${intFormat.format(row.group.local)} · ${percentFormat.format(row.group.local / row.total)}` },
                { label: 'Fornecedores ativos', value: intFormat.format(row.total), strong: true },
            ],
        }),
        describe: (row) => `${row.label}: ${intFormat.format(row.total)} ${supplierWord(row.total)}, ${intFormat.format(row.group.homologated)} homologados, `
            + `${intFormat.format(row.group.docValid)} com documentação válida, ${intFormat.format(row.group.local)} locais`,
    });
}

/* Vencimentos à frente: régua de prazo + documentos mais urgentes */

const BUCKETS = [
    { key: 'expired', label: 'Vencidos', test: (days) => days < 0 },
    { key: 'soon', label: 'Até 30 dias', test: (days) => days >= 0 && days <= 30 },
    { key: 'mid', label: '31 a 60 dias', test: (days) => days > 30 && days <= 60 },
    { key: 'late', label: '61 a 90 dias', test: (days) => days > 60 && days <= HORIZON_DAYS },
];

function dueText(document_, days) {
    if (days < 0) return docStatusText(document_);
    if (days === 0) return 'Vence hoje';
    if (days === 1) return 'Vence amanhã';
    return `Vence em ${intFormat.format(days)} dias`;
}

function renderExpiry(rows) {
    const upcoming = [];
    rows.forEach((entry) => {
        entry.documents
            .filter((document_) => document_.hasExpiry && document_.expiryDate)
            .forEach((document_) => {
                const days = daysUntil(document_.expiryDate);
                if (days <= HORIZON_DAYS) upcoming.push({ entry, document: document_, days });
            });
    });
    upcoming.sort((a, b) => compareDocuments(a.document, b.document));

    const suppliersHit = new Set(upcoming.map((item) => item.entry.supplier.id)).size;
    expirySubtitle.textContent = upcoming.length > 0
        ? `${intFormat.format(upcoming.length)} ${upcoming.length === 1 ? 'documento vencido' : 'documentos vencidos'} ou a vencer em até ${HORIZON_DAYS} dias, em ${intFormat.format(suppliersHit)} ${supplierWord(suppliersHit)}`
        : `Documentos vigentes vencidos e a vencer em até ${HORIZON_DAYS} dias`;

    // Régua: uma faixa por janela de prazo, da mais urgente para a mais distante, com "hoje" entre vencidos e a vencer
    const runway = el('ol', 'runway');
    runway.setAttribute('aria-label', 'Documentos por prazo de vencimento');
    BUCKETS.forEach((bucket) => {
        const total = count(upcoming, (item) => bucket.test(item.days));
        const item = el('li', `runway__step runway__step--${bucket.key}${total === 0 ? ' is-zero' : ''}`);
        item.setAttribute('aria-label', `${bucket.label}: ${intFormat.format(total)} ${documentWord(total)}`);
        item.append(el('span', 'runway__count', intFormat.format(total)), el('span', 'runway__track'), el('span', 'runway__label', bucket.label));
        runway.append(item);
    });

    if (upcoming.length === 0) {
        expiryBody.replaceChildren(runway, emptyState(`Nenhum documento vence nos próximos ${HORIZON_DAYS} dias`));
        return;
    }

    const list = el('ul', 'due-list');
    upcoming.slice(0, TOP_URGENT).forEach(({ entry, document: document_, days }) => {
        const tone = days < 0 ? 'expired' : days <= 30 ? 'soon' : 'later';
        const item = el('li', 'due-list__item');
        const link = el('a', 'due-list__link');
        link.href = url(`suppliers?destaque=${entry.supplier.id}`);
        link.title = `Abrir ${supplierName(entry.supplier)} em Controlar Fornecedores`;
        const what = el('span', 'due-list__what');
        what.append(el('span', 'due-list__supplier', supplierName(entry.supplier)), el('span', 'due-list__doc', document_.name));
        const when = el('span', 'due-list__when');
        when.append(el('span', `due-pill due-pill--${tone}`, dueText(document_, days)), el('span', 'due-list__date', formatDay(document_.expiryDate)));
        link.append(what, when);
        item.append(link);
        list.append(item);
    });

    const body = [runway, list];
    if (upcoming.length > TOP_URGENT) {
        const more = el('a', 'due-list__more', `Ver os outros ${intFormat.format(upcoming.length - TOP_URGENT)} em Controlar Fornecedores`);
        more.href = url('suppliers');
        body.push(more);
    }
    expiryBody.replaceChildren(...body);
}
