/* ==========================================================================
   register.js — Energia › Registrar Fatura (EMPLOYEE_ENERGY e acima).

   Carrega UCs, usinas, tipos de item e a lista de faturas (para sugerir a
   competência e as leituras a partir da última fatura da UC), monta o
   formulário de js/energy/bill-form.js e envia tudo num único POST multipart
   (parte "data" em JSON + PDF opcional em "file"). O resumo à direita
   acompanha o preenchimento; depois de registrar, a tela mostra a confirmação.
   ========================================================================== */

import '../shell.js';
import { api, url } from '../api.js';
import { toast } from '../ui.js';
import { confirmModal } from '../modal.js';
import { formatDay } from '../format.js';
import { mountBillForm, billFormData, uploadErrorText } from './bill-form.js';
import { COMPENSATION, formatKwh, formatMoney, formatMonth, plural, sumOf, el } from './energy-format.js';

const ENDPOINT = 'api/energy-bills';

const form = document.querySelector('[data-bill-form]');
const fields = document.querySelector('[data-bill-fields]');
const alertBox = document.querySelector('[data-form-alert]');
const loading = document.querySelector('[data-lookups-loading]');
const lookupsError = document.querySelector('[data-lookups-error]');
const lookupsEmpty = document.querySelector('[data-lookups-empty]');
const submitButton = document.querySelector('[data-submit]');
const submitLabel = document.querySelector('[data-submit-label]');
const submitIcon = document.querySelector('[data-submit-icon]');
const spinner = submitButton.querySelector('.btn__spinner');
const clearButton = document.querySelector('[data-clear]');
const layout = document.querySelector('[data-layout]');
const success = document.querySelector('[data-success]');

const SUBMIT_LABEL = 'Registrar fatura';

let controller = null;
let lookups = null;
let busy = false;

// Nós do resumo, buscados uma vez (o resumo é refeito a cada tecla)
const summaryNodes = Object.fromEntries([...document.querySelectorAll('[data-summary]')].map((node) => [node.dataset.summary, node]));
const progressFill = document.querySelector('[data-progress-fill]');
const progressBar = document.querySelector('[data-progress-bar]');
const progressText = document.querySelector('[data-progress-text]');
const progressCompact = document.querySelector('[data-progress-compact]');

loadLookups();

document.querySelector('[data-lookups-retry]').addEventListener('click', loadLookups);
form.addEventListener('submit', submit);
clearButton.addEventListener('click', clear);
document.querySelector('[data-register-another]').addEventListener('click', startOver);

// Sai da página com o formulário pela metade: o navegador pede confirmação
window.addEventListener('beforeunload', (event) => {
    if (controller?.isDirty() && success.hidden && !busy) event.preventDefault();
});

/* Opções -------------------------------------------------------------------- */

async function loadLookups() {
    loading.hidden = false;
    lookupsError.hidden = true;
    lookupsEmpty.hidden = true;
    submitButton.disabled = true;

    try {
        const [consumerUnits, plants, itemTypes, bills] = await Promise.all([
            api.get('api/energy-consumer-units'),
            api.get('api/energy-generation-plants'),
            api.get('api/energy-bill-item-types'),
            api.get(ENDPOINT),
        ]);
        loading.hidden = true;

        const empty = emptyReason(consumerUnits, itemTypes);
        if (empty) {
            lookupsEmpty.querySelector('[data-lookups-empty-title]').textContent = empty.title;
            lookupsEmpty.querySelector('[data-lookups-empty-text]').textContent = empty.text;
            lookupsEmpty.hidden = false;
            return;
        }

        lookups = { consumerUnits, plants, itemTypes, bills };
        mountForm();
    } catch (error) {
        loading.hidden = true;
        lookupsError.querySelector('[data-lookups-error-text]').textContent = error.message;
        lookupsError.hidden = false;
    }
}

function mountForm() {
    controller = mountBillForm(fields, { lookups, onChange: renderSummary });
    submitButton.disabled = false;
    renderSummary();
}

function emptyReason(consumerUnits, itemTypes) {
    if (!consumerUnits.some((unit) => unit.isActive)) {
        return { title: 'Nenhuma UC ativa', text: 'Cadastre a unidade consumidora em Configurações antes de lançar a primeira fatura.' };
    }
    if (!itemTypes.some((type) => type.isActive)) {
        return { title: 'Nenhum tipo de item ativo', text: 'Cadastre os tipos de item da fatura em Configurações antes de lançar.' };
    }
    return null;
}

/* Resumo ao vivo ------------------------------------------------------------ */

function setSummary(key, text, empty = 'Não informado') {
    const node = summaryNodes[key];
    const missing = text === null || text === undefined || text === '';
    node.textContent = missing ? empty : text;
    node.classList.toggle('is-empty', missing);
}

function renderSummary() {
    if (!controller) return;
    const data = controller.summary();

    setSummary('month', data.month ? formatMonth(data.month) : null, 'Competência');
    setSummary('unit', data.consumerUnitName ? `${data.consumerUnitName} · ${data.unitName}` : null, 'Escolha a UC');
    setSummary('consumedKwh', data.consumedKwh !== null && data.consumedKwh >= 0 ? formatKwh(data.consumedKwh, { unit: true }) : null, '–');
    setSummary('injectedKwh', data.injectionRequired ? (data.injectedKwh !== null && data.injectedKwh >= 0 ? formatKwh(data.injectedKwh, { unit: true }) : null) : 'Sem usina', '–');
    setSummary('compensatedKwh', data.compensatedKwh ? formatKwh(data.compensatedKwh, { unit: true }) : null, '–');
    setSummary('dueDate', data.dueDate ? formatDay(data.dueDate) : null);
    setSummary('items', data.itemCount ? `${data.itemsLabel} · ${formatMoney(data.itemsSum)}` : null, 'Nenhum');
    setSummary('totalAmount', data.totalAmount !== null ? formatMoney(data.totalAmount) : null);
    setSummary('file', data.fileName, 'Sem PDF');

    const fraction = data.needed ? data.done / data.needed : 0;
    progressFill.style.width = `${Math.round(fraction * 100)}%`;
    progressBar.setAttribute('aria-valuenow', fraction.toFixed(2));
    const progress = `${data.done} de ${data.needed} obrigatórios`;
    progressText.textContent = progress;
    progressCompact.textContent = progress;
}

/* Envio --------------------------------------------------------------------- */

function showAlert(message) {
    alertBox.querySelector('span').textContent = message ?? '';
    alertBox.hidden = !message;
    if (message) alertBox.scrollIntoView({ block: 'center', behavior: 'smooth' });
}

function setBusy(value, label = 'Registrando...') {
    busy = value;
    submitButton.disabled = value;
    clearButton.disabled = value;
    spinner.hidden = !value;
    submitIcon.hidden = value;
    submitLabel.textContent = value ? label : SUBMIT_LABEL;
}

async function submit(event) {
    event.preventDefault();
    if (!controller || busy) return;
    showAlert(null);

    const result = controller.collect();
    if (!result) return;

    setBusy(true, result.file ? 'Enviando 0%' : 'Registrando...');
    try {
        const created = await api.upload(ENDPOINT, billFormData(result), {
            onProgress: result.file
                ? (fraction) => setBusy(true, fraction < 1 ? `Enviando ${Math.round(fraction * 100)}%` : 'Registrando...')
                : undefined,
        });
        setBusy(false);
        // A recém-registrada vira a "última" da UC para as sugestões da próxima
        lookups.bills.push(created);
        showSuccess(created);
        toast(`Fatura de ${created.consumerUnitName} em ${formatMonth(created.referenceMonth)} registrada.`);
    } catch (error) {
        setBusy(false);
        showAlert(uploadErrorText(error, controller));
    }
}

async function clear() {
    if (!controller?.isDirty()) return;
    const confirmed = await confirmModal({
        title: 'Limpar o formulário',
        message: 'Tudo o que foi preenchido nesta fatura será descartado.',
        confirmLabel: 'Limpar',
        tone: 'danger',
        iconName: 'trash',
        onConfirm: async () => {},
    });
    if (!confirmed) return;
    showAlert(null);
    controller.reset();
    controller.focus();
}

/* Confirmação --------------------------------------------------------------- */

function showSuccess(bill) {
    const compensated = sumOf(bill.items.filter((item) => item.category === COMPENSATION).map((item) => item.kwh));

    document.querySelector('[data-success-text]').textContent =
        `A fatura de ${bill.consumerUnitName} em ${formatMonth(bill.referenceMonth, { long: true })} já aparece no Controlar Energia.`;

    const list = document.querySelector('[data-success-list]');
    list.replaceChildren();
    [
        ['UC', `${bill.consumerUnitName} · ${bill.unitName}`],
        ['Competência', formatMonth(bill.referenceMonth, { long: true })],
        ['Consumo', formatKwh(bill.consumedKwh, { unit: true })],
        ['Injeção', bill.injectedKwh === null ? 'Sem usina no mês' : formatKwh(bill.injectedKwh, { unit: true })],
        ['Compensado', compensated ? formatKwh(compensated, { unit: true }) : '–'],
        ['Total', formatMoney(bill.totalAmount)],
        ['Itens', plural(bill.items.length, 'item', 'itens')],
        ['PDF', bill.file?.originalName ?? 'Sem PDF'],
    ].forEach(([label, value]) => {
        const row = el('div');
        row.append(el('dt', null, label), el('dd', null, value));
        list.append(row);
    });

    document.querySelector('[data-success-view]').href = url(`energy?destaque=${bill.id}`);
    layout.hidden = true;
    success.hidden = false;
    success.querySelector('#sucesso-title').focus();
    window.scrollTo({ top: 0, behavior: 'smooth' });
}

function startOver() {
    success.hidden = true;
    layout.hidden = false;
    showAlert(null);
    // Mesmas opções; a lista de faturas já inclui a recém-registrada (sugestões da próxima)
    controller.reset();
    controller.focus();
}
