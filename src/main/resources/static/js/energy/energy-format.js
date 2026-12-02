/* ==========================================================================
   energy-format.js — rótulos, números e máscaras do módulo de Energia,
   compartilhados pelo Registrar Fatura, Controlar Energia e Configurações.
   ========================================================================== */

import { monthLabel, currencyFormat } from '../format.js';
import { url } from '../api.js';

export const COMPENSATION = 'COMPENSATION';

export const CATEGORY_LABELS = {
    CONSUMPTION: 'Consumo',
    COMPENSATION: 'Compensação',
    ADJUSTMENT: 'Ajuste',
    CHARGE: 'Encargo',
};

// Ordem das categorias nos selects de tipo de item
export const CATEGORY_ORDER = ['CONSUMPTION', 'COMPENSATION', 'ADJUSTMENT', 'CHARGE'];

export const CONNECTION_LABELS = {
    SINGLE_PHASE: 'Monofásica',
    TWO_PHASE: 'Bifásica',
    THREE_PHASE: 'Trifásica',
};

// Limites das colunas NUMERIC (iguais aos @Digits dos DTOs)
export const MAX_BILL_BYTES = 8 * 1024 * 1024;

/* Números ------------------------------------------------------------------ */

const kwhFormat = new Intl.NumberFormat('pt-BR', { minimumFractionDigits: 0, maximumFractionDigits: 3 });
const percentNumberFormat = new Intl.NumberFormat('pt-BR', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const decimalFormats = new Map();

// BigDecimal da API chega como número; null continua null
export function toNumber(value) {
    if (value === null || value === undefined || value === '') return null;
    const number = Number(value);
    return Number.isFinite(number) ? number : null;
}

// Soma ignorando vazios (null quando nada foi somado)
export function sumOf(values) {
    return values.reduce((total, value) => {
        const number = toNumber(value);
        return number === null ? total : (total ?? 0) + number;
    }, null);
}

// kWh e leituras: até 3 casas, sem zeros à direita ("20.000" / "410,2")
export function formatKwh(value, { unit = false } = {}) {
    const number = toNumber(value);
    if (number === null) return '–';
    return unit ? `${kwhFormat.format(number)} kWh` : kwhFormat.format(number);
}

export function formatMoney(value) {
    const number = toNumber(value);
    return number === null ? '–' : currencyFormat.format(number);
}

// 26.67 (já em %) -> "26,67%"
export function formatPercent(value) {
    const number = toNumber(value);
    return number === null ? '–' : `${percentNumberFormat.format(number)}%`;
}

function decimalFormat(decimals, pad) {
    const key = `${decimals}:${pad}`;
    if (!decimalFormats.has(key)) {
        decimalFormats.set(key, new Intl.NumberFormat('pt-BR', {
            minimumFractionDigits: pad ? decimals : 0,
            maximumFractionDigits: decimals,
        }));
    }
    return decimalFormats.get(key);
}

/**
 * Máscara de número decimal em pt-BR enquanto digita: pontos de milhar automáticos e a vírgula
 * abrindo as casas decimais ("12590,5" -> "12.590,5"). Mesmo contrato do MONEY_MASK dos processos
 * (format, parse, finalize), usado pelos campos montados aqui e pelos modais de js/modal.js.
 *   integer: dígitos inteiros aceitos; decimals: casas; signed: aceita "-" no início;
 *   pad: completa as casas ao sair do campo (moeda: "1.500" -> "1.500,00").
 */
function decimalMask({ integer = 9, decimals = 3, signed = false, pad = false } = {}) {
    const split = (text) => {
        const raw = String(text ?? '');
        const negative = signed && raw.trim().startsWith('-');
        const clean = raw.replace(/[^\d,]/g, '');
        const comma = clean.indexOf(',');
        const whole = (comma === -1 ? clean : clean.slice(0, comma)).replace(/^0+(?=\d)/, '').slice(0, integer);
        const fraction = comma === -1 || decimals === 0 ? null : clean.slice(comma + 1).replace(/,/g, '').slice(0, decimals);
        return { negative, whole, fraction };
    };

    const format = (value) => {
        if (value === null || value === undefined || value === '') return '';
        if (typeof value === 'number') return Number.isFinite(value) ? decimalFormat(decimals, pad).format(value) : '';
        const { negative, whole, fraction } = split(value);
        const grouped = whole.replace(/\B(?=(\d{3})+(?!\d))/g, '.');
        const sign = negative ? '-' : '';
        if (fraction === null) return sign + grouped;
        return `${sign}${grouped || '0'},${fraction}`;
    };

    const parse = (text) => {
        const { negative, whole, fraction } = split(text);
        if (!whole && !fraction) return null;
        const number = Number(`${whole || '0'}.${fraction || '0'}`);
        return negative && number !== 0 ? -number : number;
    };

    const finalize = (text) => {
        const value = parse(text);
        return value === null ? '' : decimalFormat(decimals, pad).format(value);
    };

    // significant: o applyMask de js/ui.js conta o "-" dos negativos para o cursor não pular para antes dele
    return { format, parse, finalize, inputMode: signed ? 'text' : 'decimal', significant: signed ? /[\d,-]/ : /[\d,]/ };
}

export const KWH_MASK = decimalMask({ integer: 9, decimals: 3 });
export const READING_MASK = KWH_MASK; // mesma precisão (9,3) da coluna das leituras
export const MULTIPLIER_MASK = decimalMask({ integer: 7, decimals: 3 });
export const CAPACITY_MASK = decimalMask({ integer: 8, decimals: 2 });
export const PERCENT_MASK = decimalMask({ integer: 3, decimals: 2 });
export const UNIT_PRICE_MASK = decimalMask({ integer: 6, decimals: 8 });
export const SIGNED_MONEY_MASK = decimalMask({ integer: 10, decimals: 2, signed: true, pad: true });

/* Competência -------------------------------------------------------------- */

// "2026-03-01" -> "mar/2026"; com long: "março de 2026"
export function formatMonth(iso, { long = false } = {}) {
    if (!iso) return '–';
    const key = iso.slice(0, 7);
    return long ? monthLabel(key, { long: true }) : `${monthLabel(key)}/${key.slice(0, 4)}`;
}

// "2026-03" ou "2026-03-15" -> "2026-03-01"
export function firstDayIso(value) {
    return value ? `${value.slice(0, 7)}-01` : null;
}

// Competência seguinte: "2026-12-01" -> "2027-01-01"
export function nextMonthIso(iso) {
    const [year, month] = iso.split('-').map(Number);
    return month === 12 ? `${year + 1}-01-01` : `${year}-${String(month + 1).padStart(2, '0')}-01`;
}

// Último dia do mês da competência ("2026-02-01" -> "2026-02-28")
function lastDayIso(iso) {
    const [year, month] = iso.split('-').map(Number);
    const day = new Date(Date.UTC(year, month, 0)).getUTCDate();
    return `${iso.slice(0, 7)}-${String(day).padStart(2, '0')}`;
}

export function currentMonthIso() {
    const now = new Date();
    return `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-01`;
}

// Espelha EnergyGenerationPlant.isOperatingIn: sem inauguração ou inaugurada até o fim do mês
export function isOperatingIn(plant, monthIso) {
    return !plant.commissioningDate || plant.commissioningDate <= lastDayIso(monthIso);
}

/* Textos ------------------------------------------------------------------- */

export function plural(count, one, many) {
    return `${count.toLocaleString('pt-BR')} ${count === 1 ? one : many}`;
}

// Comparador de texto em pt-BR (um Intl.Collator só, em vez de localeCompare com locale a cada comparação)
export const compareText = new Intl.Collator('pt-BR').compare;

export function el(tag, className, text) {
    const node = document.createElement(tag);
    if (className) node.className = className;
    if (text !== undefined && text !== null) node.textContent = text;
    return node;
}

// Placeholder de carregamento dos modais e do formulário (css/energy.css)
export function loadingBlock(lines = 3) {
    const box = el('div', 'bill-loading');
    box.setAttribute('aria-busy', 'true');
    for (let i = 0; i < lines; i++) box.append(el('span', 'skeleton'));
    return box;
}

/* Faturas e UCs ------------------------------------------------------------ */

// Link para o PDF da fatura (abre em outra aba)
export function billFileLink(billId, content, className) {
    const link = el('a', className);
    link.href = url(`api/energy-bills/${billId}/file`);
    link.target = '_blank';
    link.rel = 'noopener';
    if (content instanceof Node) link.append(content);
    else if (content) link.textContent = content;
    return link;
}

// UCs agrupadas pela unidade ({ group, options } dos selects); inativas só a de keepId, marcada
export function consumerUnitGroups(consumerUnits, { keepId = null } = {}) {
    const byUnit = new Map();
    consumerUnits
        .filter((unit) => unit.isActive || unit.id === keepId)
        .sort((a, b) => compareText(a.unitName, b.unitName) || compareText(a.name, b.name))
        .forEach((unit) => {
            if (!byUnit.has(unit.unitName)) byUnit.set(unit.unitName, []);
            byUnit.get(unit.unitName).push({ value: unit.id, label: unit.isActive ? unit.name : `${unit.name} (inativa)` });
        });
    return [...byUnit].map(([group, options]) => ({ group, options }));
}
