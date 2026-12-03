/* ==========================================================================
   energy.js — tema Energia do Dashboard.

   Os números vêm prontos de GET /api/energy-dashboard?year= (o mesmo que
   alimenta os KPIs de Controlar Energia): totais, os 12 meses com a geração
   de cada usina e o resumo por UC. O ano anterior também é buscado, só para
   as variações, e as usinas (/api/energy-generation-plants) dão a capacidade,
   a fonte e a inauguração para o mapa de geração.

   Regras (as mesmas do EnergyDashboardService):
   - % renovável = kWh compensados com crédito de usina renovável ÷ kWh
     consumidos nas faturas;
   - energia gerada = leitura do inversor; sem ela, a energia injetada da
     fatura, só quando a usina é a única da UC em operação no mês;
   - variação: os mesmos meses do ano anterior (janeiro até o último mês com
     dado no ano-base), para um ano em andamento não ser comparado a um
     ano inteiro.
   ========================================================================== */

import { api, url } from '../api.js';
import { ICONS } from '../icons.js';
import { percentFormat, intFormat, monthLabel, compactCurrencyFormat } from '../format.js';
import { toNumber, formatKwh, formatMoney, isOperatingIn, currentMonthIso, compareText } from '../energy/energy-format.js';
import { stackedColumns, hbars, heatmap, tipContent } from './charts.js';

// Cores por papel (paleta de gráficos validada para daltonismo); a compensação usa o mesmo verde-água de energy.css
const COLOR_RENEWABLE = 'var(--color-chart-3)';
const COLOR_GRID = 'var(--color-chart-1)';
const COLOR_OTHER = 'var(--color-text-faint)';
const COLOR_COST = 'var(--color-chart-2)';
const COLOR_SAVING = COLOR_RENEWABLE;

const HEAT_STEPS = 5;

const filtersEl = document.querySelector('[data-energy-filters]');
const yearSelect = document.querySelector('[data-energy-year]');
const kpisEl = document.querySelector('[data-energy-kpis]');
const gridEl = document.querySelector('[data-energy-grid]');
const mixChart = document.querySelector('[data-energy-chart="mix"]');
const mixLegend = document.querySelector('[data-energy-mix-legend]');
const mixSubtitle = document.querySelector('[data-energy-mix-subtitle]');
const unitsBody = document.querySelector('[data-energy-units]');
const unitsSubtitle = document.querySelector('[data-energy-units-subtitle]');
const plantsBody = document.querySelector('[data-energy-plants]');
const plantsLegend = document.querySelector('[data-energy-plants-legend]');
const plantsSubtitle = document.querySelector('[data-energy-plants-subtitle]');
const costChart = document.querySelector('[data-energy-chart="cost"]');
const costLegend = document.querySelector('[data-energy-cost-legend]');
const costSubtitle = document.querySelector('[data-energy-cost-subtitle]');

const state = {
    status: 'idle',
    error: null,
    year: new Date().getFullYear(),
    data: null,
    previous: null,
    plants: null,
};

fillYears([state.year]);
filtersEl.addEventListener('submit', (event) => event.preventDefault());
yearSelect.addEventListener('change', () => load(Number(yearSelect.value)));

// Chamado pelo dashboard.js sempre que a aba Energia é selecionada
export function showEnergy() {
    if (state.status === 'idle') load(state.year);
    else render(); // os gráficos precisam medir o container visível
}

/* Dados -------------------------------------------------------------------- */

async function load(year) {
    state.year = year;
    state.status = 'loading';
    render();
    try {
        const [data, previous, plants] = await Promise.all([
            api.get(`api/energy-dashboard?year=${year}`),
            // Só para as variações: sem o ano anterior a aba funciona, apenas não compara
            api.get(`api/energy-dashboard?year=${year - 1}`).catch(() => null),
            state.plants ?? api.get('api/energy-generation-plants'),
        ]);
        // O ano foi trocado enquanto estas respostas vinham: as do ano novo é que valem
        if (year !== state.year) return;
        state.data = data;
        state.previous = previous;
        state.plants = plants ?? [];
        state.status = 'ready';
        fillYears(data.availableYears);
    } catch (error) {
        if (year !== state.year) return;
        state.status = 'error';
        state.error = error.message;
    }
    render();
}

function fillYears(years) {
    const options = [...new Set([...(years ?? []), state.year])].sort((a, b) => b - a);
    yearSelect.replaceChildren(...options.map((year) => {
        const option = el('option', null, String(year));
        option.value = String(year);
        return option;
    }));
    yearSelect.value = String(state.year);
}

/* Números ------------------------------------------------------------------ */

const num = (value) => toNumber(value) ?? 0;
const share = (part, total) => (total > 0 ? part / total : null);

const kwhShortFormat = new Intl.NumberFormat('pt-BR', { maximumFractionDigits: 0 });
const mwhFormat = new Intl.NumberFormat('pt-BR', { minimumFractionDigits: 1, maximumFractionDigits: 2 });
const shortPercentFormat = new Intl.NumberFormat('pt-BR', { style: 'percent', maximumFractionDigits: 1 });
const oneDecimalFormat = new Intl.NumberFormat('pt-BR', { minimumFractionDigits: 1, maximumFractionDigits: 1 });
const tariffFormat = new Intl.NumberFormat('pt-BR', { style: 'currency', currency: 'BRL', minimumFractionDigits: 2, maximumFractionDigits: 4 });

// A partir de 10.000 kWh o valor vira MWh (os KPIs e rótulos não cabem com 5+ dígitos e casas)
function energyParts(kwh) {
    if (Math.abs(kwh) >= 10000) return { value: mwhFormat.format(kwh / 1000), unit: 'MWh' };
    return { value: kwhShortFormat.format(kwh), unit: 'kWh' };
}

function energyText(kwh) {
    const { value, unit } = energyParts(kwh);
    return `${value} ${unit}`;
}

// Valores grandes em reais ficam compactos no card ("R$ 12,3 mil"); o title traz o valor exato
const moneyShort = (value) => (Math.abs(value) >= 10000 ? compactCurrencyFormat.format(value) : formatMoney(value));

// 26.67 (0 a 100, como a API manda) -> fração
const rateOf = (percentage) => (percentage === null || percentage === undefined ? null : Number(percentage) / 100);

const monthKey = (month) => month.referenceMonth.slice(0, 7);

// Último mês do ano com fatura ou geração conhecida (-1 quando o ano está vazio)
function lastMonthWithData(months) {
    for (let i = months.length - 1; i >= 0; i -= 1) {
        const month = months[i];
        if (month.billCount > 0 || month.plants.some((plant) => toNumber(plant.generatedKwh) !== null)) return i;
    }
    return -1;
}

// Somas de janeiro até o mês `last` (inclusive): base dos KPIs e da comparação com o ano anterior
function windowSums(months, last) {
    const slice = months.slice(0, last + 1);
    const sum = (field) => slice.reduce((total, month) => total + num(month[field]), 0);
    const consumed = sum('consumedKwh');
    const renewable = sum('renewableCompensatedKwh');
    return {
        bills: slice.reduce((total, month) => total + month.billCount, 0),
        billMonths: slice.filter((month) => month.billCount > 0).length,
        consumed,
        renewable,
        compensated: sum('compensatedKwh'),
        generated: sum('generatedKwh'),
        cost: sum('totalAmount'),
        saved: sum('compensatedAmount'),
        rate: share(renewable, consumed),
    };
}

// Consumo em três partes: compensado com crédito renovável, compensado com crédito não renovável e o que veio da rede
function consumptionSplit({ consumedKwh, compensatedKwh, renewableCompensatedKwh }) {
    const consumed = num(consumedKwh);
    const renewable = num(renewableCompensatedKwh);
    const other = Math.max(0, num(compensatedKwh) - renewable);
    return { consumed, renewable, other, grid: Math.max(0, consumed - renewable - other) };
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

function legendItems(items) {
    return items.map(([color, label]) => {
        const item = el('li', 'legend__item');
        const swatch = el('span', 'swatch');
        swatch.style.background = color;
        item.append(swatch, label);
        return item;
    });
}

function render() {
    yearSelect.disabled = state.status === 'loading';

    if (state.status === 'loading') return renderLoading();
    if (state.status === 'error') return renderError();
    if (state.status !== 'ready') return;

    gridEl.hidden = false;
    gridEl.parentElement.querySelector('[data-dash-error]')?.remove();

    const { data } = state;
    const last = lastMonthWithData(data.months);
    const current = windowSums(data.months, last);
    renderKpis(data, current, last);
    renderMix(data, current);
    renderUnits(data);
    renderPlants(data);
    renderCost(data, current);
}

function renderLoading() {
    gridEl.hidden = false;
    gridEl.parentElement.querySelector('[data-dash-error]')?.remove();
    kpisEl.replaceChildren(...Array.from({ length: 6 }, () => {
        const card = el('article', 'card stat');
        const label = el('span', 'skeleton skeleton--line skeleton--sm');
        label.style.width = '60%';
        const value = el('span', 'skeleton skeleton--line');
        value.style.cssText = 'width: 55%; height: 22px; margin: 8px 0 6px;';
        const foot = el('span', 'skeleton skeleton--line skeleton--sm');
        foot.style.width = '50%';
        card.append(label, value, foot);
        return card;
    }));
    [mixChart, costChart].forEach((chart) => { chart.chartDraw = null; });
    [mixLegend, plantsLegend, costLegend].forEach((legend) => legend.replaceChildren());
    [mixChart, unitsBody, plantsBody, costChart].forEach((body) => body.replaceChildren(el('div', 'skeleton chart-skeleton')));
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
    retry.addEventListener('click', () => load(state.year));
    box.append(badge, el('p', 'empty__title', 'Não foi possível carregar os indicadores de energia'), el('p', 'empty__text', state.error), retry);
    panel.append(box);
}

function emptyState(text, { register = false } = {}) {
    const box = el('div', 'empty');
    const badge = el('span', 'empty__icon');
    badge.append(icon('inbox'));
    box.append(badge, el('p', 'empty__text', text));
    if (register) {
        const link = el('a', 'btn btn--secondary btn--sm');
        link.href = url('energy/register');
        link.append(icon('plus'), el('span', null, 'Registrar fatura'));
        box.append(link);
    }
    return box;
}

/* KPIs */

// good: 'up' quando aumentar é bom, 'down' quando diminuir é bom; points: diferença em pontos percentuais
function deltaNode(current, previous, { good, points = false }) {
    if (previous === null || previous === undefined || current === null) return null;
    let text;
    let direction;
    if (points) {
        const diff = (current - previous) * 100;
        direction = Math.abs(diff) < 0.005 ? 0 : Math.sign(diff);
        text = `${Math.abs(diff).toLocaleString('pt-BR', { minimumFractionDigits: 2, maximumFractionDigits: 2 })} p.p.`;
    } else {
        if (previous === 0) return current > 0 ? el('span', 'delta delta--neutral', 'novo') : null;
        const change = (current - previous) / previous;
        direction = Math.abs(change) < 0.00005 ? 0 : Math.sign(change);
        text = percentFormat.format(Math.abs(change));
    }
    const tone = direction === 0 ? 'neutral' : ((direction > 0) === (good === 'up') ? 'good' : 'bad');
    const node = el('span', `delta delta--${tone}`);
    node.append(icon(direction > 0 ? 'arrowUp' : direction < 0 ? 'arrowDown' : 'minus'), text);
    return node;
}

// "vs. 2025" com o ano completo; "vs. jan–mai/2025" com o ano em andamento
function compareLabel(last) {
    const previousYear = state.year - 1;
    if (last === 11) return `vs. ${previousYear}`;
    const first = monthLabel(`${previousYear}-01`);
    if (last === 0) return `vs. ${first}/${previousYear}`;
    return `vs. ${first}–${monthLabel(`${previousYear}-${String(last + 1).padStart(2, '0')}`)}/${previousYear}`;
}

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

function foot(delta, text) {
    // Variação e texto em blocos separados: sem espaço, o rodapé quebra entre os dois, não no meio da variação
    const node = el('p', 'stat__foot');
    if (delta) node.append(delta);
    node.append(el('span', null, text));
    return node;
}

function renderKpis(data, cur, last) {
    const prevSums = state.previous && last >= 0 ? windowSums(state.previous.months, last) : null;
    const prev = prevSums && (prevSums.bills > 0 || prevSums.generated > 0) ? prevSums : null;
    const vs = prev ? compareLabel(last) : (last < 0 ? `Sem dados em ${state.year}` : `Sem dados de ${state.year - 1} para comparar`);
    const compareTitle = prev ? ` · Comparado aos mesmos meses de ${state.year - 1}` : '';

    // 1. % renovável (obrigatório)
    const ratePct = cur.rate === null ? '–' : percentFormat.format(cur.rate);
    const renewableCard = statCard({
        label: 'Energia renovável', iconName: 'sun', tone: 'accent', value: ratePct,
        title: `Energia compensada com créditos de usinas renováveis ÷ energia consumida nas faturas (${formatKwh(cur.renewable)} de ${formatKwh(cur.consumed, { unit: true })})${compareTitle}`,
    });
    const meter = el('div', 'stat__meter stat__meter--renewable');
    meter.setAttribute('role', 'img');
    meter.setAttribute('aria-label', `Energia renovável: ${ratePct}`);
    const fill = el('span');
    fill.style.width = `${((cur.rate ?? 0) * 100).toFixed(1)}%`;
    meter.append(fill);
    renewableCard.append(meter, foot(deltaNode(cur.rate, prev?.rate ?? null, { good: 'up', points: true }), vs));

    // 2. Energia gerada (obrigatório)
    const generated = energyParts(cur.generated);
    const generatedCard = statCard({
        label: 'Energia gerada', iconName: 'zap', value: generated.value, unit: generated.unit,
        title: `${formatKwh(cur.generated, { unit: true })} gerados pelas usinas. Vale a leitura do inversor; sem ela, a energia injetada na fatura da UC${compareTitle}`,
    });
    generatedCard.append(foot(deltaNode(cur.generated, prev?.generated, { good: 'up' }), vs));

    // 3. Energia consumida
    const consumed = energyParts(cur.consumed);
    const consumedCard = statCard({
        label: 'Energia consumida', iconName: 'plug', value: consumed.value, unit: consumed.unit,
        title: `${formatKwh(cur.consumed, { unit: true })} consumidos, somando as faturas de todas as UCs${compareTitle}`,
    });
    consumedCard.append(foot(deltaNode(cur.consumed, prev?.consumed, { good: 'down' }), vs));

    // 4. Custo com energia e tarifa média
    const tariff = share(cur.cost, cur.consumed);
    const costCard = statCard({
        label: 'Custo com energia', iconName: 'receipt', value: moneyShort(cur.cost),
        title: `${formatMoney(cur.cost)} pagos em ${intFormat.format(cur.bills)} ${cur.bills === 1 ? 'fatura' : 'faturas'}`,
    });
    costCard.append(foot(null, tariff === null ? 'Sem consumo no ano' : `${tariffFormat.format(tariff)} por kWh consumido`));

    // 5. Economia com a geração
    const avoided = share(cur.saved, cur.cost + cur.saved);
    const savedCard = statCard({
        label: 'Economia com a geração', iconName: 'coins', value: moneyShort(cur.saved),
        title: `${formatMoney(cur.saved)} abatidos das faturas pelos itens de compensação (créditos das usinas). Sem eles, as faturas somariam ${formatMoney(cur.cost + cur.saved)}`,
    });
    savedCard.append(foot(null, avoided === null ? 'Sem faturas no ano' : `${percentFormat.format(avoided)} da conta evitada`));

    // 6. Saldo de créditos
    const balance = toNumber(data.totals.creditBalanceKwh);
    const balanceParts = balance === null ? null : energyParts(balance);
    const balanceCard = statCard({
        label: 'Saldo de créditos', iconName: 'gauge',
        value: balanceParts ? balanceParts.value : '–', unit: balanceParts?.unit,
        title: 'Soma do saldo de créditos da fatura mais recente de cada UC no ano',
    });
    const monthlyConsumption = cur.billMonths > 0 ? cur.consumed / cur.billMonths : 0;
    balanceCard.append(foot(null, balance === null
        ? 'Nenhuma fatura informou saldo'
        : (monthlyConsumption > 0 ? `≈ ${oneDecimalFormat.format(balance / monthlyConsumption)} meses de consumo médio` : 'Sem consumo no ano')));

    kpisEl.replaceChildren(renewableCard, generatedCard, consumedCard, costCard, savedCard, balanceCard);
}

/* Origem da energia consumida: colunas empilhadas por mês */

function monthCategories(data) {
    return data.months.map((month, index) => ({
        key: monthKey(month),
        label: monthLabel(monthKey(month)),
        sublabel: index === 0 ? String(data.year) : '',
    }));
}

function renderMix(data, cur) {
    const splits = data.months.map(consumptionSplit);
    const hasOther = splits.some((split) => split.other > 0);
    const series = [
        { key: 'renewable', label: 'Compensada renovável', color: COLOR_RENEWABLE },
        ...(hasOther ? [{ key: 'other', label: 'Compensada não renovável', color: COLOR_OTHER }] : []),
        { key: 'grid', label: 'Rede, sem compensação', color: COLOR_GRID },
    ];
    mixLegend.replaceChildren(...legendItems(series.map((s) => [s.color, s.label])));

    if (cur.bills === 0) {
        mixSubtitle.textContent = 'Consumo por mês: compensado com geração renovável e vindo da rede';
        mixChart.chartDraw = null;
        mixChart.replaceChildren(emptyState(`Nenhuma fatura registrada em ${data.year}`, { register: true }));
        return;
    }

    mixSubtitle.textContent = `${energyText(cur.consumed)} consumidos em ${data.year}, ${percentFormat.format(cur.rate ?? 0)} compensados com geração renovável`;
    const categories = monthCategories(data);
    const valueOf = (key, seriesKey) => splits[categories.findIndex((c) => c.key === key)]?.[seriesKey] ?? 0;

    stackedColumns(mixChart, {
        categories,
        series,
        value: valueOf,
        formatValue: (kwh) => energyText(kwh),
        tooltip: (index) => {
            const split = splits[index];
            const month = data.months[index];
            return tipContent({
                title: monthLabel(categories[index].key, { long: true }),
                rows: [
                    ...series.map((s) => ({
                        color: s.color,
                        label: s.label,
                        value: split.consumed > 0 ? `${formatKwh(split[s.key], { unit: true })} · ${percentFormat.format(split[s.key] / split.consumed)}` : '0 kWh',
                    })),
                    { label: 'Consumo total', value: formatKwh(split.consumed, { unit: true }), strong: true },
                ],
                note: month.billCount > 0
                    ? `${percentFormat.format(rateOf(month.renewablePercentage) ?? 0)} renovável · ${intFormat.format(month.billCount)} ${month.billCount === 1 ? 'fatura' : 'faturas'}`
                    : 'Sem fatura no mês',
            });
        },
        describe: (index) => {
            const split = splits[index];
            const parts = series.map((s) => `${s.label} ${formatKwh(split[s.key], { unit: true })}`);
            return `${monthLabel(categories[index].key, { long: true })}: consumo ${formatKwh(split.consumed, { unit: true })}, `
                + `${percentFormat.format(rateOf(data.months[index].renewablePercentage) ?? 0)} renovável; ${parts.join(', ')}`;
        },
    });
    mixChart.querySelector('svg')?.setAttribute('aria-label', `Origem da energia consumida por mês em ${data.year}`);
}

/* Por unidade consumidora */

function renderUnits(data) {
    const units = data.consumerUnits ?? [];
    if (units.length === 0) {
        unitsSubtitle.textContent = 'Consumo do ano e quanto dele foi renovável';
        unitsBody.replaceChildren(emptyState(`Nenhuma UC com fatura em ${data.year}`));
        return;
    }

    unitsSubtitle.textContent = `Consumo e % renovável de ${intFormat.format(units.length)} ${units.length === 1 ? 'UC' : 'UCs'}, maior primeiro`;
    const rows = units
        .map((unit) => ({ unit, split: consumptionSplit(unit) }))
        .sort((a, b) => b.split.consumed - a.split.consumed || compareText(a.unit.consumerUnitName, b.unit.consumerUnitName))
        .map(({ unit, split }) => ({
            key: String(unit.consumerUnitId),
            label: unit.consumerUnitName,
            total: split.consumed,
            // Curto para caber ao lado do nome sem empurrá-lo para duas linhas: o subtítulo diz que o % é o renovável
            // e o tooltip traz o valor exato
            totalText: `${energyText(split.consumed)} · ${shortPercentFormat.format(rateOf(unit.renewablePercentage) ?? 0)}`,
            segments: [
                { key: 'renewable', color: COLOR_RENEWABLE, value: split.renewable },
                { key: 'other', color: COLOR_OTHER, value: split.other },
                { key: 'grid', color: COLOR_GRID, value: split.grid },
            ],
            unit,
            split,
        }));

    const chart = el('div');
    chart.setAttribute('role', 'group');
    chart.setAttribute('aria-label', `Consumo por unidade consumidora: ${rows.map((row) => `${row.label} ${energyText(row.total)}`).join('; ')}`);
    const legend = el('ul', 'legend hbars__legend');
    const usedOther = rows.some((row) => row.split.other > 0);
    legend.append(...legendItems([
        [COLOR_RENEWABLE, 'Compensada renovável'],
        ...(usedOther ? [[COLOR_OTHER, 'Compensada não renovável']] : []),
        [COLOR_GRID, 'Rede'],
    ]));
    unitsBody.replaceChildren(chart, legend);

    hbars(chart, {
        rows,
        tooltip: (row) => {
            const balance = toNumber(row.unit.creditBalanceKwh);
            return tipContent({
                title: `${row.label} · ${row.unit.unitName}`,
                rows: [
                    { color: COLOR_RENEWABLE, label: 'Compensada renovável', value: formatKwh(row.split.renewable, { unit: true }) },
                    ...(row.split.other > 0 ? [{ color: COLOR_OTHER, label: 'Compensada não renovável', value: formatKwh(row.split.other, { unit: true }) }] : []),
                    { color: COLOR_GRID, label: 'Rede', value: formatKwh(row.split.grid, { unit: true }) },
                    { label: 'Consumo total', value: formatKwh(row.split.consumed, { unit: true }), strong: true },
                    { label: 'Renovável', value: percentFormat.format(rateOf(row.unit.renewablePercentage) ?? 0) },
                    { label: 'Custo', value: formatMoney(row.unit.totalAmount) },
                    { label: 'Economia com a geração', value: formatMoney(row.unit.compensatedAmount) },
                    { label: 'Saldo de créditos', value: balance === null ? 'Não informado' : formatKwh(balance, { unit: true }) },
                ],
                note: `${intFormat.format(row.unit.billCount)} ${row.unit.billCount === 1 ? 'fatura' : 'faturas'} no ano`,
            });
        },
        describe: (row) => `${row.label}: ${formatKwh(row.split.consumed, { unit: true })} consumidos, `
            + `${percentFormat.format(rateOf(row.unit.renewablePercentage) ?? 0)} renovável, custo ${formatMoney(row.unit.totalAmount)}`,
    });
}

/* Geração por usina: mapa de calor usina x mês */

const SOURCE_TEXT = { INVERTER: 'Leitura do inversor', BILL: 'Energia injetada na fatura' };

function plantRows(data) {
    const thisMonth = currentMonthIso();
    const yearEnd = `${data.year}-12-01`;

    return state.plants
        .map((plant) => {
            const generation = data.months.map((month) => month.plants.find((item) => item.plantId === plant.id) ?? null);
            const cells = data.months.map((month, index) => {
                const monthIso = month.referenceMonth;
                if (!isOperatingIn(plant, monthIso)) return { state: 'off', reason: 'before' };
                const kwh = toNumber(generation[index]?.generatedKwh);
                if (kwh !== null) return { state: 'value', value: kwh, source: generation[index].generationSource, flag: generation[index].generationSource === 'BILL' };
                if (monthIso > thisMonth) return { state: 'off', reason: 'future' };
                return { state: 'missing' };
            });
            return { plant, cells };
        })
        // Usina inaugurada depois do ano fica de fora; desativada hoje só entra se gerou no ano (o dashboard é histórico)
        .filter(({ plant, cells }) => isOperatingIn(plant, yearEnd) && (plant.isActive || cells.some((cell) => cell.state === 'value')))
        .sort((a, b) => compareText(a.plant.name, b.plant.name))
        .map(({ plant, cells }) => {
            const values = cells.filter((cell) => cell.state === 'value');
            const total = values.reduce((sum, cell) => sum + cell.value, 0);
            const capacity = toNumber(plant.installedCapacityKwp);
            const specificYield = capacity > 0 && values.length > 0 ? total / capacity : null;
            // Sem capacidade cadastrada a linha mostra só a fonte; o tooltip da usina diz que o kWp não foi informado
            return {
                key: String(plant.id),
                label: plant.name,
                meta: capacity > 0 ? `${plant.sourceTypeName} · ${oneDecimalFormat.format(capacity)} kWp` : plant.sourceTypeName,
                totalText: values.length > 0 ? energyText(total) : '–',
                totalMeta: specificYield === null ? null : `${kwhShortFormat.format(specificYield)} kWh/kWp`,
                cells,
                plant,
                total,
                capacity,
                specificYield,
                counts: {
                    inverter: values.filter((cell) => cell.source === 'INVERTER').length,
                    bill: values.filter((cell) => cell.source === 'BILL').length,
                    missing: cells.filter((cell) => cell.state === 'missing').length,
                },
            };
        });
}

function renderPlantsLegend() {
    const scale = el('li', 'legend__item heat-legend__scale');
    const steps = el('span', 'heat-legend__steps');
    for (let step = 1; step <= HEAT_STEPS; step += 1) {
        const swatch = el('span', 'heat-legend__step');
        swatch.dataset.step = String(step);
        steps.append(swatch);
    }
    scale.append('Menos', steps, 'Mais');

    const flagged = el('li', 'legend__item');
    flagged.append(el('span', 'heat-legend__swatch heat-legend__swatch--flag'), 'Estimada pela fatura');
    const missing = el('li', 'legend__item');
    missing.append(el('span', 'heat-legend__swatch heat-legend__swatch--missing'), 'Sem dado');
    plantsLegend.replaceChildren(scale, flagged, missing);
}

function renderPlants(data) {
    renderPlantsLegend();
    const rows = plantRows(data);
    if (rows.length === 0) {
        plantsSubtitle.textContent = 'Energia gerada em cada mês, com o total e a produtividade do ano';
        plantsBody.replaceChildren(emptyState(`Nenhuma usina em operação em ${data.year}`));
        return;
    }

    const total = rows.reduce((sum, row) => sum + row.total, 0);
    const missing = rows.reduce((sum, row) => sum + row.counts.missing, 0);
    plantsSubtitle.textContent = `${energyText(total)} gerados por ${intFormat.format(rows.length)} ${rows.length === 1 ? 'usina' : 'usinas'} em ${data.year}`
        + (missing > 0 ? `; ${intFormat.format(missing)} ${missing === 1 ? 'mês sem dado' : 'meses sem dado'}` : '');

    const categories = monthCategories(data);
    const cellNote = (cell) => {
        if (cell.state === 'missing') return 'Sem leitura do inversor e sem fatura que permita estimar';
        if (cell.state === 'off') return cell.reason === 'future' ? 'Mês ainda não fechado' : 'Usina ainda não inaugurada';
        return cell.source === 'BILL' ? 'Estimada pela energia injetada (não inclui o autoconsumo)' : null;
    };
    const cellValue = (cell) => (cell.state === 'value' ? formatKwh(cell.value, { unit: true }) : '–');

    heatmap(plantsBody, {
        columns: categories.map((category) => ({ key: category.key, label: category.label })),
        rows,
        steps: HEAT_STEPS,
        totalLabel: 'No ano',
        tooltip: (row, index) => {
            const cell = row.cells[index];
            const tipRows = [{ color: cell.state === 'value' ? 'var(--color-chart-4)' : null, label: 'Gerado', value: cellValue(cell), strong: true }];
            if (cell.state === 'value') {
                tipRows.push({ label: 'Origem', value: SOURCE_TEXT[cell.source] ?? '–' });
                if (row.capacity > 0) tipRows.push({ label: 'Produtividade', value: `${oneDecimalFormat.format(cell.value / row.capacity)} kWh/kWp` });
            }
            return tipContent({ title: `${row.label} · ${monthLabel(categories[index].key, { long: true })}`, rows: tipRows, note: cellNote(cell) });
        },
        rowTooltip: (row) => tipContent({
            title: row.label,
            rows: [
                { label: 'Gerado no ano', value: row.totalText, strong: true },
                { label: 'Capacidade instalada', value: row.capacity > 0 ? `${oneDecimalFormat.format(row.capacity)} kWp` : 'Não informada' },
                { label: 'Produtividade', value: row.specificYield === null ? '–' : `${kwhShortFormat.format(row.specificYield)} kWh/kWp` },
                { label: 'Meses pelo inversor', value: intFormat.format(row.counts.inverter) },
                { label: 'Meses pela fatura', value: intFormat.format(row.counts.bill) },
                { label: 'Meses sem dado', value: intFormat.format(row.counts.missing) },
            ],
            note: `Fonte: ${row.plant.sourceTypeName}${row.plant.isRenewable ? ' (renovável)' : ' (não renovável)'}`,
        }),
        describe: (row) => `${row.label}, ${row.meta}: ${row.totalText} gerados no ano`
            + (row.totalMeta ? `, ${row.totalMeta}` : '')
            + (row.counts.missing > 0 ? `, ${intFormat.format(row.counts.missing)} ${row.counts.missing === 1 ? 'mês' : 'meses'} sem dado` : ''),
        describeCell: (row, index) => {
            const cell = row.cells[index];
            const month = monthLabel(categories[index].key, { long: true });
            if (cell.state === 'value') return `${month}: ${cellValue(cell)}, ${(SOURCE_TEXT[cell.source] ?? '').toLowerCase()}`;
            return `${month}: ${cellNote(cell).toLowerCase()}`;
        },
    });
}

/* Custo e economia por mês: colunas agrupadas */

function renderCost(data, cur) {
    const series = [
        { key: 'cost', label: 'Custo pago', color: COLOR_COST },
        { key: 'saved', label: 'Economia com a geração', color: COLOR_SAVING },
    ];
    costLegend.replaceChildren(...legendItems(series.map((s) => [s.color, s.label])));

    if (cur.bills === 0) {
        costSubtitle.textContent = 'Valor pago nas faturas e valor abatido pelas compensações';
        costChart.chartDraw = null;
        costChart.replaceChildren(emptyState(`Nenhuma fatura registrada em ${data.year}`));
        return;
    }

    costSubtitle.textContent = `${formatMoney(cur.cost)} pagos e ${formatMoney(cur.saved)} economizados em ${data.year}`;
    const categories = monthCategories(data);
    const values = data.months.map((month) => ({ cost: num(month.totalAmount), saved: num(month.compensatedAmount) }));
    const valueOf = (key, seriesKey) => values[categories.findIndex((c) => c.key === key)]?.[seriesKey] ?? 0;

    stackedColumns(costChart, {
        grouped: true,
        // No agrupado o rótulo sairia só na 1ª série (custo, a coluna baixa) e ficaria solto entre as de economia
        caps: false,
        categories,
        series,
        value: valueOf,
        formatValue: (value) => compactCurrencyFormat.format(value),
        tooltip: (index) => {
            const { cost, saved } = values[index];
            const avoided = share(saved, cost + saved);
            return tipContent({
                title: monthLabel(categories[index].key, { long: true }),
                rows: [
                    { color: COLOR_COST, label: 'Custo pago', value: formatMoney(cost) },
                    { color: COLOR_SAVING, label: 'Economia com a geração', value: formatMoney(saved) },
                    { label: 'Sem a geração seria', value: formatMoney(cost + saved), strong: true },
                ],
                note: data.months[index].billCount === 0 ? 'Sem fatura no mês' : `${percentFormat.format(avoided ?? 0)} da conta evitada`,
            });
        },
        describe: (index) => `${monthLabel(categories[index].key, { long: true })}: custo ${formatMoney(values[index].cost)}, economia ${formatMoney(values[index].saved)}`,
    });
    costChart.querySelector('svg')?.setAttribute('aria-label', `Custo pago e economia com a geração por mês em ${data.year}`);
}
