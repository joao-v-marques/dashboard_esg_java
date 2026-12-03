/* ==========================================================================
   energy.js — Energia › Controlar Energia (EMPLOYEE_ENERGY e acima).

   - Indicadores do ano-base: GET /api/energy-dashboard?year= (resposta de um
     ano que deixou de estar selecionado é descartada).
   - Aba Faturas: a planilha, uma linha por UC e competência, com filtros e
     ordenação no cliente e a linha de totais. "Ver" abre o detalhe com os
     itens; "Editar" abre o formulário de js/energy/bill-form.js num modal e
     salva com PUT multipart.
   - Aba Geração das usinas: grade usina x mês com as leituras do inversor
     (lançar = POST, corrigir = PUT); sem leitura, mostra a injeção da fatura
     que o dashboard usa no lugar (única usina da UC no mês).
   ?destaque=<id> (vindo do Registrar Fatura) abre o ano da fatura e a destaca.
   ========================================================================== */

import '../shell.js';
import { api } from '../api.js';
import { ICONS } from '../icons.js';
import { openCustomModal, openFormModal, confirmModal, detailSection } from '../modal.js';
import { renderTable } from '../data-table.js';
import { toast, normalize, consumeQueryParam } from '../ui.js';
import { formatDay, dateTimeFormat } from '../format.js';
import { mountBillForm, billFormData, uploadErrorText } from './bill-form.js';
import {
    CATEGORY_LABELS, KWH_MASK, formatKwh, formatMoney, formatMonth, formatPercent, currentMonthIso,
    isOperatingIn, plural, toNumber, sumOf, el, compareText, loadingBlock, billFileLink,
} from './energy-format.js';

const yearSelect = document.querySelector('[data-year]');
const tabsEl = document.querySelector('[data-tabs]');
const kpisEl = document.querySelector('[data-kpis]');
const filtersForm = document.querySelector('[data-filters]');
const filtersToggle = document.querySelector('[data-filters-toggle]');
const filtersToggleLabel = document.querySelector('[data-filters-toggle-label]');
const clearButton = filtersForm.querySelector('[data-filters-clear]');
const resultsEl = document.querySelector('[data-results]');
const billsTable = document.querySelector('[data-bills-table]');
const generationTable = document.querySelector('[data-generation-table]');

const inputs = {
    search: filtersForm.elements.search,
    unit: filtersForm.elements.unit,
    consumerUnit: filtersForm.elements.consumerUnit,
    pdf: filtersForm.elements.pdf,
};

// Direção inicial ao clicar numa coluna: números e datas começam do maior
const DEFAULT_DIR = { month: 'desc', uc: 'asc', consumed: 'desc', injected: 'desc', compensated: 'desc', balance: 'desc', due: 'desc', total: 'desc' };

const state = {
    status: 'loading',
    error: null,
    tab: 'bills',
    year: null,
    bills: [],
    searchText: new Map(), // id da fatura -> texto normalizado da busca (refeito ao carregar)
    lookups: { consumerUnits: [], plants: [], itemTypes: [] },
    records: [],
    dashboard: null,
    dashboardStatus: 'loading',
    filters: { search: '', unit: '', consumerUnit: '', pdf: '' },
    sort: { key: 'month', dir: 'desc' },
    highlightId: Number(consumeQueryParam('destaque')) || null,
};

/* Dados --------------------------------------------------------------------- */

async function load() {
    state.status = 'loading';
    render();
    try {
        const [bills, consumerUnits, plants, itemTypes, records] = await Promise.all([
            api.get('api/energy-bills'),
            api.get('api/energy-consumer-units'),
            api.get('api/energy-generation-plants'),
            api.get('api/energy-bill-item-types'),
            api.get('api/energy-generation-records'),
        ]);
        setBills(bills);
        state.records = records;
        state.lookups = { consumerUnits, plants, itemTypes };
        state.status = 'ready';
        if (state.year === null) state.year = initialYear();
    } catch (error) {
        state.status = 'error';
        state.error = error.message;
    }
    fillYears();
    fillFilterOptions();
    render();
    if (state.status === 'ready') loadDashboard();
}

function setBills(bills) {
    state.bills = bills;
    state.searchText = new Map(bills.map((bill) => [bill.id, normalize(
        `${bill.consumerUnitName} ${bill.unitName} ${formatMonth(bill.referenceMonth)} ${formatMonth(bill.referenceMonth, { long: true })}`,
    )]));
}

// Ano da fatura em destaque; senão o atual, se já tiver fatura; senão o mais recente com fatura
function initialYear() {
    const highlighted = state.bills.find((bill) => bill.id === state.highlightId);
    if (highlighted) return Number(highlighted.referenceMonth.slice(0, 4));
    const current = new Date().getFullYear();
    const years = billYears();
    return years.includes(current) || !years.length ? current : years[0];
}

function billYears() {
    return [...new Set(state.bills.map((bill) => Number(bill.referenceMonth.slice(0, 4))))].sort((a, b) => b - a);
}

async function loadDashboard() {
    const year = state.year;
    state.dashboardStatus = 'loading';
    renderKpis();
    try {
        const dashboard = await api.get(`api/energy-dashboard?year=${year}`);
        if (year !== state.year) return; // o ano mudou enquanto carregava
        state.dashboard = dashboard;
        state.dashboardStatus = 'ready';
        fillYears(); // inclui os anos que só têm leituras de inversor (availableYears)
    } catch (error) {
        if (year !== state.year) return;
        state.dashboard = null;
        state.dashboardStatus = 'error';
        toast(error.message, { type: 'danger' });
    }
    renderKpis();
    renderGeneration();
}

// Recarrega depois de salvar só o que mudou (faturas ou leituras), mantendo ano, filtros e aba
async function reload({ bills = false, records = false }) {
    try {
        const [billRows, recordRows] = await Promise.all([
            bills ? api.get('api/energy-bills') : null,
            records ? api.get('api/energy-generation-records') : null,
        ]);
        if (billRows) setBills(billRows);
        if (recordRows) state.records = recordRows;
    } catch (error) {
        toast(error.message, { type: 'danger' });
    }
    if (bills) {
        fillYears();
        fillFilterOptions();
        renderBills();
    }
    loadDashboard();
}

/* Barra do topo e filtros --------------------------------------------------- */

function bindToolbar() {
    yearSelect.addEventListener('change', () => {
        state.year = Number(yearSelect.value);
        state.dashboard = null;
        render();
        loadDashboard();
    });

    tabsEl.addEventListener('click', (event) => {
        const tab = event.target.closest('[data-tab]');
        if (!tab || tab.dataset.tab === state.tab) return;
        state.tab = tab.dataset.tab;
        renderTabs();
    });

    // Setas alternam as abas (padrão de tablist)
    tabsEl.addEventListener('keydown', (event) => {
        if (event.key !== 'ArrowLeft' && event.key !== 'ArrowRight') return;
        state.tab = state.tab === 'bills' ? 'generation' : 'bills';
        renderTabs();
        tabsEl.querySelector(`[data-tab="${state.tab}"]`).focus();
    });
}

function fillYears() {
    const years = new Set([new Date().getFullYear(), ...billYears(), ...(state.dashboard?.availableYears ?? [])]);
    if (state.year) years.add(state.year);
    const sorted = [...years].sort((a, b) => b - a);
    yearSelect.replaceChildren(...sorted.map((year) => new Option(String(year), String(year))));
    yearSelect.value = String(state.year ?? sorted[0]);
    yearSelect.disabled = state.status !== 'ready';
}

function fillFilterOptions() {
    const keep = (select, options, all) => {
        const selected = select.value;
        select.replaceChildren(new Option(all, ''), ...options.map(([value, label]) => new Option(label, String(value))));
        select.value = options.some(([value]) => String(value) === selected) ? selected : '';
    };
    const units = [...new Set(state.lookups.consumerUnits.map((unit) => unit.unitName))].sort(compareText);
    keep(inputs.unit, units.map((name) => [name, name]), 'Todas');
    const consumerUnits = state.lookups.consumerUnits
        .filter((unit) => !state.filters.unit || unit.unitName === state.filters.unit)
        .sort((a, b) => compareText(a.name, b.name));
    keep(inputs.consumerUnit, consumerUnits.map((unit) => [unit.id, unit.isActive ? unit.name : `${unit.name} (inativa)`]), 'Todas');
    state.filters.consumerUnit = inputs.consumerUnit.value;
}

function bindFilters() {
    filtersForm.addEventListener('input', () => {
        const unitChanged = inputs.unit.value !== state.filters.unit;
        state.filters = {
            search: inputs.search.value,
            unit: inputs.unit.value,
            consumerUnit: inputs.consumerUnit.value,
            pdf: inputs.pdf.value,
        };
        // A lista de UCs acompanha a unidade escolhida
        if (unitChanged) fillFilterOptions();
        renderBills();
    });
    filtersForm.addEventListener('submit', (event) => event.preventDefault());
    filtersForm.addEventListener('reset', () => {
        // Depois do reset nativo limpar os campos
        setTimeout(() => {
            state.filters = { search: '', unit: '', consumerUnit: '', pdf: '' };
            fillFilterOptions();
            renderBills();
        });
    });
    filtersToggle.addEventListener('click', () => {
        const open = !filtersForm.classList.contains('is-open');
        filtersForm.classList.toggle('is-open', open);
        filtersToggle.setAttribute('aria-expanded', String(open));
        if (open) inputs.search.focus();
    });
}

/* Renderização -------------------------------------------------------------- */

// Trocar de aba só mostra o outro painel: as duas tabelas já estão montadas
function renderTabs() {
    tabsEl.querySelectorAll('[data-tab]').forEach((tab) => {
        const active = tab.dataset.tab === state.tab;
        tab.setAttribute('aria-selected', String(active));
        tab.setAttribute('aria-pressed', String(active));
        tab.tabIndex = active ? 0 : -1;
    });
    document.querySelectorAll('[data-panel]').forEach((panel) => { panel.hidden = panel.dataset.panel !== state.tab; });
}

function render() {
    renderTabs();
    document.querySelector('[data-bills-title]').textContent = state.year ? `Faturas de ${state.year}` : 'Faturas';
    document.querySelector('[data-generation-title]').textContent = state.year ? `Geração das usinas em ${state.year}` : 'Geração das usinas';

    renderKpis();
    renderBills();
    renderGeneration();
}

function setKpi(key, value, hint, unit) {
    const valueEl = kpisEl.querySelector(`[data-kpi="${key}"]`);
    if (value === null) {
        valueEl.innerHTML = '<span class="skeleton skeleton--line" style="width: 96px"></span>';
    } else {
        valueEl.replaceChildren(value);
        if (unit) valueEl.append(el('span', 'kpi__unit', unit));
    }
    kpisEl.querySelector(`[data-kpi-hint="${key}"]`).textContent = hint ?? '';
}

function renderKpis() {
    const totals = state.dashboardStatus === 'ready' ? state.dashboard?.totals : null;
    if (!totals) {
        const failed = state.dashboardStatus === 'error' || state.status === 'error';
        ['consumed', 'generated', 'compensated', 'amount'].forEach((key) => setKpi(key, failed ? '–' : null, failed ? 'Indicadores indisponíveis' : ''));
        kpisEl.querySelector('[data-kpi-meter-fill]').style.width = '0%';
        return;
    }
    const count = totals.billCount;
    setKpi('consumed', formatKwh(totals.consumedKwh), count ? `${plural(count, 'fatura', 'faturas')} em ${state.year}` : `Nenhuma fatura em ${state.year}`, 'kWh');
    setKpi('generated', formatKwh(totals.generatedKwh), 'Inversor ou, sem leitura, injeção da fatura', 'kWh');
    setKpi('compensated', formatKwh(totals.compensatedKwh), `${formatPercent(totals.renewablePercentage)} do consumo veio de fonte renovável`, 'kWh');
    setKpi('amount', formatMoney(totals.totalAmount), count ? `Média de ${formatMoney(toNumber(totals.totalAmount) / count)} por fatura` : '');
    const percentage = Math.min(100, Math.max(0, toNumber(totals.renewablePercentage) ?? 0));
    kpisEl.querySelector('[data-kpi-meter-fill]').style.width = `${percentage}%`;
}

/* Aba Faturas --------------------------------------------------------------- */

function yearBills() {
    return state.bills.filter((bill) => bill.referenceMonth.startsWith(String(state.year)));
}

function visibleBills(yearRows) {
    const term = normalize(state.filters.search.trim());
    return yearRows
        .filter((bill) => !state.filters.unit || bill.unitName === state.filters.unit)
        .filter((bill) => !state.filters.consumerUnit || String(bill.consumerUnitId) === state.filters.consumerUnit)
        .filter((bill) => !state.filters.pdf || (state.filters.pdf === 'with') === Boolean(bill.file))
        .filter((bill) => !term || state.searchText.get(bill.id).includes(term));
}

// Vazios sempre no fim, em qualquer direção
function compareNullable(a, b, dir) {
    if (a === null && b === null) return 0;
    if (a === null) return 1;
    if (b === null) return -1;
    return dir === 'asc' ? a - b : b - a;
}

function sortBills(rows) {
    const { key, dir } = state.sort;
    const sign = dir === 'asc' ? 1 : -1;
    const byName = (a, b) => compareText(a.consumerUnitName, b.consumerUnitName);
    const numeric = {
        consumed: 'consumedKwh', injected: 'injectedKwh', compensated: 'compensatedKwh', balance: 'creditBalanceKwh', total: 'totalAmount',
    };
    return rows.slice().sort((a, b) => {
        let result = 0;
        if (key === 'month') result = sign * a.referenceMonth.localeCompare(b.referenceMonth);
        else if (key === 'uc') result = sign * byName(a, b) || b.referenceMonth.localeCompare(a.referenceMonth);
        else if (key === 'due') result = compareNullable(a.dueDate ? Date.parse(a.dueDate) : null, b.dueDate ? Date.parse(b.dueDate) : null, dir);
        else result = compareNullable(toNumber(a[numeric[key]]), toNumber(b[numeric[key]]), dir);
        return result || byName(a, b);
    });
}

function numberCell(value, { money = false, muted = false } = {}) {
    const number = toNumber(value);
    if (number === null) return el('span', 'sheet__empty', '–');
    return el('span', `sheet__num${money ? ' sheet__num--money' : ''}${muted ? ' sheet__num--muted' : ''}${number < 0 ? ' is-negative' : ''}`,
        money ? formatMoney(number) : formatKwh(number));
}

// kWh do fluxo com as leituras que o geraram logo abaixo (anterior → atual), como na régua do formulário
function flowCell(value, previous, current) {
    const cell = el('span', 'sheet__flow');
    cell.append(numberCell(value));
    if (toNumber(current) !== null) {
        const reading = el('span', 'sheet__reading');
        reading.title = 'Leitura anterior → leitura atual';
        reading.append(el('span', null, formatKwh(previous)), el('span', 'sheet__reading-arrow', '→'), el('span', null, formatKwh(current)));
        cell.append(reading);
    }
    return cell;
}

function billColumns() {
    return [
        { label: 'Competência', sortKey: 'month', className: 'col-month', render: (bill) => el('span', 'sheet__month', formatMonth(bill.referenceMonth)) },
        {
            label: 'UC', sortKey: 'uc', className: 'col-uc col-stack-full',
            render: (bill) => {
                const cell = el('span', 'sheet__uc');
                cell.append(el('span', 'sheet__uc-name', bill.consumerUnitName), el('span', 'sheet__uc-unit', bill.unitName));
                return cell;
            },
        },
        {
            label: 'Consumo (kWh)', sortKey: 'consumed', className: 'col-num col-strong col-flow',
            render: (bill) => flowCell(bill.consumedKwh, bill.consumptionPreviousReading, bill.consumptionCurrentReading),
        },
        {
            label: 'Injetado (kWh)', sortKey: 'injected', className: 'col-num col-flow',
            render: (bill) => flowCell(bill.injectedKwh, bill.injectionPreviousReading, bill.injectionCurrentReading),
        },
        { label: 'Compensado (kWh)', sortKey: 'compensated', className: 'col-num', render: (bill) => numberCell(bill.compensatedKwh) },
        { label: 'Saldo (kWh)', sortKey: 'balance', className: 'col-num', render: (bill) => numberCell(bill.creditBalanceKwh, { muted: true }) },
        { label: 'Vencimento', sortKey: 'due', className: 'col-nowrap', render: (bill) => (bill.dueDate ? formatDay(bill.dueDate) : '–') },
        { label: 'Total', sortKey: 'total', className: 'col-num col-strong', render: (bill) => numberCell(bill.totalAmount, { money: true }) },
        { label: 'PDF', className: 'col-file', render: fileCell },
    ];
}

function fileCell(bill) {
    if (!bill.file) return el('span', 'sheet__empty', '–');
    const link = billFileLink(bill.id, null, 'icon-btn');
    link.innerHTML = ICONS.file;
    link.setAttribute('aria-label', `Abrir o PDF da fatura de ${bill.consumerUnitName} em ${formatMonth(bill.referenceMonth)}`);
    link.dataset.tooltip = bill.file.originalName;
    return link;
}

function billsFooter(rows) {
    const total = (key) => sumOf(rows.map((bill) => bill[key]));
    return (column) => {
        switch (column.sortKey) {
            case 'month': return 'Total';
            case 'uc': return plural(rows.length, 'fatura', 'faturas');
            case 'consumed': return numberCell(total('consumedKwh'));
            case 'injected': return numberCell(total('injectedKwh'));
            case 'compensated': return numberCell(total('compensatedKwh'));
            case 'total': return numberCell(total('totalAmount'), { money: true });
            default: return null;
        }
    };
}

function renderBills() {
    const yearRows = yearBills();
    const rows = state.status === 'ready' ? sortBills(visibleBills(yearRows)) : [];

    const active = Object.values(state.filters).filter((value) => value !== '').length;
    clearButton.disabled = active === 0;
    filtersToggleLabel.textContent = active ? `Filtros (${active})` : 'Filtros';
    [inputs.unit, inputs.consumerUnit, inputs.pdf].forEach((input) => input.classList.toggle('is-set', input.value !== ''));

    resultsEl.replaceChildren();
    if (state.status === 'ready') {
        resultsEl.append('Exibindo ', el('strong', null, String(rows.length)));
        resultsEl.append(rows.length === yearRows.length
            ? ` ${rows.length === 1 ? 'fatura' : 'faturas'} de ${state.year}`
            : ` de ${plural(yearRows.length, 'fatura', 'faturas')} de ${state.year}`);
    }

    renderTable(billsTable, {
        state: state.status,
        className: 'table--sheet',
        columns: billColumns(),
        rows,
        rowClass: (bill) => (bill.id === state.highlightId ? 'is-highlight' : ''),
        actions: (bill) => [
            { icon: 'eye', label: 'Ver fatura', onClick: () => openDetail(bill) },
            { icon: 'edit', label: 'Editar fatura', onClick: () => openEdit(bill) },
        ],
        sort: state.sort,
        onSort: (key) => {
            state.sort = { key, dir: state.sort.key === key ? (state.sort.dir === 'asc' ? 'desc' : 'asc') : DEFAULT_DIR[key] };
            renderBills();
        },
        footer: billsFooter(rows),
        stack: true,
        errorText: state.error,
        onRetry: load,
        empty: yearRows.length
            ? { title: 'Nenhuma fatura encontrada', text: 'Revise a busca ou limpe os filtros.' }
            : { title: `Nenhuma fatura em ${state.year}`, text: 'Registre a fatura do mês ou escolha outro ano-base.' },
    });

    if (state.highlightId && rows.some((bill) => bill.id === state.highlightId)) flashRow();
}

// Rola e agenda a limpeza uma vez por destaque: os re-renders da busca/filtros só mantêm a classe
let flashedId = null;

function flashRow() {
    const id = state.highlightId;
    if (flashedId === id) return;
    flashedId = id;
    billsTable.querySelector('tr.is-highlight')?.scrollIntoView({ block: 'center', behavior: 'smooth' });
    setTimeout(() => {
        if (flashedId === id) flashedId = null;
        if (state.highlightId !== id) return;
        state.highlightId = null;
        billsTable.querySelectorAll('tr.is-highlight').forEach((tr) => tr.classList.remove('is-highlight'));
    }, 2600);
}

/* Detalhe da fatura --------------------------------------------------------- */

function itemsTable(detail) {
    const wrap = el('div');
    const sum = sumOf(detail.items.filter((item) => item.countsInTotal).map((item) => item.amount)) ?? 0;
    renderTable(wrap, {
        state: 'ready',
        className: 'bill-items-table',
        rows: detail.items,
        rowClass: (item) => (item.countsInTotal ? '' : 'is-informative'),
        columns: [
            {
                label: 'Tipo',
                render: (item) => {
                    const type = el('span', 'bill-item-type');
                    type.append(
                        el('span', null, item.itemTypeName),
                        el('span', `category-tag category-tag--${item.category.toLowerCase()}`, CATEGORY_LABELS[item.category] ?? item.category),
                    );
                    return type;
                },
            },
            { label: 'Usina', render: (item) => item.generationPlantName ?? '–' },
            { label: 'Descrição', render: (item) => item.description ?? '–' },
            { label: 'kWh', className: 'col-num', render: (item) => numberCell(item.kwh) },
            {
                label: 'Tarifa', className: 'col-num',
                render: (item) => (item.unitPrice === null
                    ? el('span', 'sheet__empty', '–')
                    : el('span', 'sheet__num', `R$ ${Number(item.unitPrice).toLocaleString('pt-BR', { maximumFractionDigits: 8 })}`)),
            },
            { label: 'Valor', className: 'col-num', render: (item) => numberCell(item.amount, { money: true }) },
        ],
        footer: (column, index) => {
            if (index === 0) return 'Soma do que entra no total';
            return index === 5 ? numberCell(sum, { money: true }) : null;
        },
    });
    return wrap;
}

function auditText(name, when) {
    return name ? `${name}, ${dateTimeFormat.format(new Date(when))}` : null;
}

async function openDetail(bill) {
    let detail = null;
    const result = await openCustomModal({
        title: `Fatura de ${formatMonth(bill.referenceMonth, { long: true })}`,
        description: `${bill.consumerUnitName} · ${bill.unitName}`,
        iconName: 'receipt',
        size: 'xl',
        render: async ({ body, footer, finish, showAlert, makeButton }) => {
            body.classList.add('modal__body--sections');
            const loading = loadingBlock();
            body.append(loading);

            const close = makeButton('Fechar', 'secondary');
            close.addEventListener('click', () => finish(false));
            footer.append(close);

            try {
                detail = await api.get(`api/energy-bills/${bill.id}`);
            } catch (error) {
                loading.remove();
                showAlert(error.message);
                return;
            }
            loading.remove();

            const reading = (label, value, unit = false) => ({ label, value: formatKwh(value, { unit }), mono: true });
            body.append(
                detailSection({
                    title: 'Fatura', full: true, columns: 4,
                    items: [
                        { label: 'Competência', value: formatMonth(detail.referenceMonth, { long: true }) },
                        { label: 'Vencimento', value: detail.dueDate ? formatDay(detail.dueDate) : null },
                        { label: 'Total', value: formatMoney(detail.totalAmount), mono: true },
                        { label: 'Saldo de créditos', value: detail.creditBalanceKwh === null ? null : formatKwh(detail.creditBalanceKwh, { unit: true }), mono: true },
                        { label: 'PDF', value: detail.file ? billFileLink(detail.id, detail.file.originalName) : 'Sem PDF' },
                        { label: 'Lançada por', value: auditText(detail.insertedByName, detail.createdAt) },
                        { label: 'Última alteração', value: auditText(detail.updatedByName, detail.updatedAt) ?? 'Sem alterações' },
                    ],
                }),
                detailSection({
                    title: 'Consumo', columns: 4,
                    items: [
                        reading('Leitura anterior', detail.consumptionPreviousReading),
                        reading('Leitura atual', detail.consumptionCurrentReading),
                        reading('Constante', detail.meterMultiplier),
                        reading('Consumo', detail.consumedKwh, true),
                    ],
                }),
                detailSection({
                    title: 'Injeção', columns: 4,
                    items: detail.injectionCurrentReading === null
                        ? [{ label: 'Leituras', value: 'Sem usina em operação no mês', full: true }]
                        : [
                            reading('Leitura anterior', detail.injectionPreviousReading),
                            reading('Leitura atual', detail.injectionCurrentReading),
                            reading('Constante', detail.meterMultiplier),
                            reading('Injetado', detail.injectedKwh, true),
                        ],
                }),
            );

            const itemsBox = el('section', 'detail-section detail-section--full');
            itemsBox.append(el('h3', 'detail-section__title', `Itens (${detail.items.length})`), itemsTable(detail));
            body.append(itemsBox);

            if (detail.notes) {
                body.append(detailSection({ title: 'Observações', full: true, items: [{ label: 'Observações', value: detail.notes, full: true, long: true }] }));
            }

            const edit = makeButton('Editar fatura', 'primary');
            edit.addEventListener('click', () => finish('edit'));
            footer.append(edit);
        },
    });
    // O detalhe já carregado segue para a edição, sem buscar a fatura de novo
    if (result === 'edit') openEdit(bill, detail);
}

/* Edição da fatura ---------------------------------------------------------- */

async function openEdit(bill, loaded = null) {
    const saved = await openCustomModal({
        title: 'Editar fatura',
        description: `${bill.consumerUnitName} · ${formatMonth(bill.referenceMonth, { long: true })}. Os itens enviados substituem os atuais.`,
        iconName: 'edit',
        size: 'xl',
        render: async ({ body, footer, form, finish, dismiss, setCloseGuard, setBusy, showAlert, makeButton, setButtonBusy }) => {
            const loading = loadingBlock();
            body.append(loading);

            const cancel = makeButton('Cancelar', 'secondary');
            const submit = makeButton('Salvar alterações', 'primary', 'submit');
            submit.disabled = true;
            cancel.addEventListener('click', dismiss);
            footer.append(cancel, submit);

            let controller;
            // Cancelar, X, Esc ou clique fora com alterações: pergunta antes de descartar
            setCloseGuard(() => (controller?.isDirty() ? confirmModal({
                title: 'Descartar alterações?',
                message: 'As alterações feitas nesta fatura ainda não foram salvas.',
                confirmLabel: 'Descartar',
                tone: 'danger',
                onConfirm: () => {},
            }) : true));

            try {
                const detail = loaded ?? await api.get(`api/energy-bills/${bill.id}`);
                const container = el('div');
                controller = mountBillForm(container, {
                    lookups: { ...state.lookups, bills: state.bills },
                    bill: detail,
                });
                loading.replaceWith(container);
                submit.disabled = false;
            } catch (error) {
                loading.remove();
                showAlert(error.message);
                return;
            }

            form.addEventListener('submit', async (event) => {
                event.preventDefault();
                showAlert(null);
                const result = controller.collect();
                if (!result) return;

                setBusy(true);
                cancel.disabled = true;
                setButtonBusy(submit, true, 'Salvando...', 'Salvar alterações');
                try {
                    const updated = await api.upload(`api/energy-bills/${bill.id}`, billFormData(result), { method: 'PUT' });
                    finish(updated ?? bill);
                } catch (error) {
                    setBusy(false);
                    cancel.disabled = false;
                    setButtonBusy(submit, false, 'Salvando...', 'Salvar alterações');
                    showAlert(uploadErrorText(error, controller));
                    if (!body.querySelector('.is-invalid')) body.scrollTo({ top: 0, behavior: 'smooth' });
                }
            });
        },
    });
    if (!saved) return;
    // UC e competência como ficaram depois da edição
    toast(`Fatura de ${saved.consumerUnitName} em ${formatMonth(saved.referenceMonth)} atualizada.`);
    state.highlightId = bill.id;
    await reload({ bills: true });
}

/* Aba Geração das usinas ---------------------------------------------------- */

const MONTHS = Array.from({ length: 12 }, (_, index) => String(index + 1).padStart(2, '0'));

// Antes do primeiro carregamento o ano ainda é null: o cabeçalho (só o nome do mês) usa o ano atual
function monthIso(month) {
    return `${state.year ?? new Date().getFullYear()}-${month}-01`;
}

// Geração por usina e mês: leitura do inversor e, sem ela, a injeção da fatura que o dashboard considerou
function generationIndex() {
    const records = new Map();
    state.records
        .filter((record) => record.referenceMonth.startsWith(String(state.year)))
        .forEach((record) => records.set(`${record.generationPlantId}|${record.referenceMonth}`, record));

    const fromBill = new Map();
    // O dashboard é zerado ao trocar de ano e respostas atrasadas são descartadas: é sempre o do ano da tela
    (state.dashboard?.months ?? []).forEach((month) => {
        month.plants
            .filter((plant) => plant.generationSource === 'BILL')
            .forEach((plant) => fromBill.set(`${plant.plantId}|${month.referenceMonth}`, toNumber(plant.generatedKwh)));
    });
    return { records, fromBill };
}

function generationRows(index) {
    const hasValue = (plant) => MONTHS.some((month) => index.records.has(`${plant.id}|${monthIso(month)}`) || index.fromBill.has(`${plant.id}|${monthIso(month)}`));
    return state.lookups.plants
        .filter((plant) => plant.isActive || hasValue(plant))
        .sort((a, b) => compareText(a.name, b.name));
}

function valueOf(index, plant, iso) {
    const record = index.records.get(`${plant.id}|${iso}`);
    if (record) return toNumber(record.grossGenerationKwh);
    return index.fromBill.get(`${plant.id}|${iso}`) ?? null;
}

function generationCell(index, plant, month) {
    const iso = monthIso(month);
    const record = index.records.get(`${plant.id}|${iso}`) ?? null;
    const billValue = index.fromBill.get(`${plant.id}|${iso}`);
    const label = `${plant.name}, ${formatMonth(iso, { long: true })}`;

    const future = iso > currentMonthIso();
    const beforeCommissioning = !isOperatingIn(plant, iso);
    if (!record && (future || beforeCommissioning)) {
        const off = el('span', 'gen-cell gen-cell--off', '·');
        off.title = future ? 'Mês futuro' : `Antes da inauguração (${formatDay(plant.commissioningDate)})`;
        return off;
    }

    const button = el('button', `gen-cell${record ? ' gen-cell--inverter' : ''}${!record && billValue !== undefined ? ' gen-cell--bill' : ''}`);
    button.type = 'button';
    if (record) {
        button.textContent = formatKwh(record.grossGenerationKwh);
        button.setAttribute('aria-label', `${label}: ${formatKwh(record.grossGenerationKwh, { unit: true })} no inversor. Corrigir leitura`);
    } else if (billValue !== undefined) {
        button.textContent = formatKwh(billValue);
        button.setAttribute('aria-label', `${label}: ${formatKwh(billValue, { unit: true })} pela injeção da fatura. Lançar leitura do inversor`);
    } else {
        button.append(el('span', 'gen-cell__add', '+'));
        button.setAttribute('aria-label', `${label}: sem leitura. Lançar leitura do inversor`);
    }

    if (!plant.isActive && !record) {
        button.disabled = true;
        button.title = 'Usina inativa: reative em Configurações para lançar leituras';
        return button;
    }
    button.addEventListener('click', () => openGeneration(plant, iso, record));
    return button;
}

function renderGeneration() {
    const index = generationIndex();
    const rows = state.status === 'ready' ? generationRows(index) : [];
    const monthTotals = state.dashboard?.months ?? null;

    const columns = [
        {
            label: 'Usina', className: 'col-plant col-stack-full',
            render: (plant) => {
                const cell = el('span', 'sheet__uc');
                const name = el('span', 'sheet__uc-name', plant.name);
                if (!plant.isActive) name.append(el('span', 'badge badge--muted', 'Inativa'));
                cell.append(name, el('span', 'sheet__uc-unit', `${plant.consumerUnitName} · ${plant.sourceTypeName}`));
                return cell;
            },
        },
        ...MONTHS.map((month) => ({
            label: formatMonth(monthIso(month)).slice(0, 3),
            className: 'col-num col-gen',
            render: (plant) => generationCell(index, plant, month),
        })),
        {
            label: 'Total', className: 'col-num col-strong',
            render: (plant) => numberCell(sumOf(MONTHS.map((month) => valueOf(index, plant, monthIso(month))))),
        },
    ];

    renderTable(generationTable, {
        state: state.status,
        className: 'table--sheet table--generation',
        columns,
        rows,
        stack: false,
        footer: (column, position) => {
            if (position === 0) return 'Total do mês';
            if (position === columns.length - 1) return numberCell(monthTotals ? sumOf(monthTotals.map((month) => month.generatedKwh)) : null);
            return monthTotals ? numberCell(monthTotals[position - 1]?.generatedKwh) : el('span', 'sheet__empty', '…');
        },
        errorText: state.error,
        onRetry: load,
        empty: { title: 'Nenhuma usina cadastrada', text: 'Cadastre as usinas em Configurações para lançar a geração.' },
    });
}

async function openGeneration(plant, iso, record) {
    const saved = await openFormModal({
        title: record ? 'Corrigir leitura do inversor' : 'Lançar leitura do inversor',
        description: `${plant.name} · ${formatMonth(iso, { long: true })}`,
        iconName: 'sun',
        size: 'sm',
        submitLabel: record ? 'Salvar leitura' : 'Lançar leitura',
        busyLabel: 'Salvando...',
        fields: [
            {
                name: 'grossGenerationKwh', label: 'Geração bruta', required: true, mask: KWH_MASK, suffix: 'kWh', full: true,
                help: 'Total gerado no mês, como mostra o inversor.',
            },
            { name: 'notes', label: 'Observações', type: 'textarea', rows: 2, full: true, placeholder: 'Ex.: inversor parado de 10 a 14' },
        ],
        values: record ? { grossGenerationKwh: toNumber(record.grossGenerationKwh), notes: record.notes } : {},
        onSubmit: (data) => {
            const payload = { generationPlantId: plant.id, referenceMonth: iso, grossGenerationKwh: data.grossGenerationKwh, notes: data.notes };
            return record
                ? api.put(`api/energy-generation-records/${record.id}`, payload)
                : api.post('api/energy-generation-records', payload);
        },
    });
    if (!saved) return;
    toast(record ? 'Leitura do inversor corrigida.' : 'Leitura do inversor lançada.');
    await reload({ records: true });
}

/* Início -------------------------------------------------------------------- */

// No fim do módulo: o primeiro render já usa constantes declaradas acima (ex.: MONTHS, flashedId),
// que antes da própria linha ainda não existem (ReferenceError e a tela presa no carregamento)
kpisEl.querySelectorAll('[data-kpi-icon]').forEach((box) => { box.innerHTML = ICONS[box.dataset.kpiIcon] ?? ''; });
bindToolbar();
bindFilters();
render();
load();
