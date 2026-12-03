/* ==========================================================================
   bill-form.js — formulário da fatura de energia, o mesmo no Registrar Fatura
   (POST) e no modal "Editar fatura" do Controlar Energia (PUT).

   mountBillForm(container, { lookups, bill, onChange }) monta as quatro seções
   (UC e competência, leituras do medidor, itens, valor e anexo) e devolve:
     collect()        valida e devolve { data, file } (ou null, marcando os campos)
     showError(error) distribui um ApiError entre os campos; devolve o texto que
                      não coube em nenhum campo, para o alerta do topo
     summary()        números do momento, para o resumo ao vivo
     isDirty()        houve alguma alteração desde a montagem
     reset()          volta ao estado inicial
   lookups: { consumerUnits, plants, itemTypes, bills } das APIs de energia;
   bills (lista resumida) alimenta as sugestões a partir da última fatura da UC.
   bill: EnergyBillResponse na edição, ou null para uma fatura nova.

   As regras espelham o EnergyBillService (o backend continua sendo a
   referência): injeção só com usina em operação na competência, compensação
   com usina, kWh e valor não positivo, um item por tipo (e usina).
   Todo texto da API entra via textContent.
   ========================================================================== */

import { api } from '../api.js';
import { ICONS } from '../icons.js';
import { setFieldError, clearFieldErrors, clearErrorOnInput, applyMask } from '../ui.js';
import { formatSize } from '../suppliers/supplier-format.js';
import {
    COMPENSATION, CATEGORY_LABELS, CATEGORY_ORDER, MAX_BILL_BYTES,
    READING_MASK, KWH_MASK, MULTIPLIER_MASK, UNIT_PRICE_MASK, SIGNED_MONEY_MASK,
    compareText, billFileLink, consumerUnitGroups, toNumber, formatKwh, formatMoney, formatMonth, firstDayIso, nextMonthIso,
    isOperatingIn, plural, el,
} from './energy-format.js';

let uid = 0;

const ITEM_FIELDS = ['itemTypeId', 'generationPlantId', 'description', 'kwh', 'unitPrice', 'amount'];

function icon(name, className) {
    const wrap = el('span', className);
    wrap.innerHTML = ICONS[name] ?? '';
    wrap.setAttribute('aria-hidden', 'true');
    return wrap;
}

const round = (value, decimals) => {
    const factor = 10 ** decimals;
    return Math.round(value * factor) / factor;
};

/* Campos ------------------------------------------------------------------- */

// Mesma marcação dos formulários do app (.field + [data-field-error]), para o setFieldError funcionar.
// Exportados com textInput e fillSelect para os formulários próprios do módulo (rateio de créditos)
export function field(name, label, { required = false, optional = !required, help, className = '', hiddenLabel = false } = {}) {
    const id = `bill-${name.replace(/[^\w]+/g, '-')}-${++uid}`;
    const wrapper = el('div', `field${className ? ` ${className}` : ''}`);
    wrapper.dataset.field = name;

    const labelEl = el('label', `field__label${hiddenLabel ? ' bill-item__label' : ''}`, label);
    labelEl.htmlFor = id;
    if (required) {
        const mark = el('span', 'field__required', '*');
        mark.setAttribute('aria-hidden', 'true');
        labelEl.append(' ', mark);
    } else if (optional && !hiddenLabel) {
        labelEl.append(' ', el('span', 'field__optional', '(opcional)'));
    }

    const control = el('div', 'field__control');
    const error = el('p', 'field__error');
    error.id = `${id}-error`;
    error.dataset.fieldError = '';
    error.hidden = true;

    wrapper.append(labelEl, control);
    let helpEl = null;
    if (help) {
        helpEl = el('p', 'field__help', help);
        helpEl.id = `${id}-help`;
        wrapper.append(helpEl);
    }
    wrapper.append(error);
    return { wrapper, control, id, describedBy: [helpEl?.id, error.id].filter(Boolean).join(' '), helpEl };
}

export function textInput(shell, { mask, placeholder, maxLength, prefix, suffix, type = 'text' } = {}) {
    const input = el('input', 'field__input field__input--plain');
    input.type = type;
    input.id = shell.id;
    input.autocomplete = 'off';
    input.setAttribute('aria-describedby', shell.describedBy);
    if (placeholder) input.placeholder = placeholder;
    if (maxLength) input.maxLength = maxLength;
    if (mask) {
        input.inputMode = mask.inputMode;
        input.classList.add('bill-input--num');
        input.addEventListener('input', () => applyMask(input, mask.format, mask.significant));
        input.addEventListener('blur', () => { input.value = mask.finalize(input.value); });
    }
    shell.control.append(input);
    if (prefix) {
        input.classList.add('field__input--with-prefix');
        const node = el('span', 'field__prefix', prefix);
        node.setAttribute('aria-hidden', 'true');
        shell.control.prepend(node);
    }
    if (suffix) {
        input.classList.add('field__input--with-suffix');
        const node = el('span', 'field__suffix', suffix);
        node.setAttribute('aria-hidden', 'true');
        shell.control.append(node);
    }
    return input;
}

function selectInput(shell, placeholder) {
    const select = el('select', 'field__input field__input--plain field__input--select');
    select.id = shell.id;
    select.setAttribute('aria-describedby', shell.describedBy);
    select.append(new Option(placeholder, ''));
    shell.control.append(select);
    return select;
}

// Opções agrupadas: [{ group, options: [{ value, label }] }]
export function fillSelect(select, placeholder, groups, selected) {
    const nodes = [new Option(placeholder, '')];
    groups.filter((group) => group.options.length).forEach((group) => {
        const optgroup = el('optgroup');
        optgroup.label = group.group;
        group.options.forEach((option) => optgroup.append(new Option(option.label, String(option.value))));
        nodes.push(optgroup);
    });
    select.replaceChildren(...nodes);
    const value = selected === null || selected === undefined ? '' : String(selected);
    select.value = select.querySelector(`option[value="${CSS.escape(value)}"]`) ? value : '';
}

function section(step, title, description) {
    const root = el('section', 'bill-section');
    const titleId = `bill-section-${++uid}`;
    root.setAttribute('aria-labelledby', titleId);
    const head = el('header', 'bill-section__head');
    const badge = el('span', 'bill-section__step', String(step));
    badge.setAttribute('aria-hidden', 'true');
    const text = el('div', 'bill-section__heading');
    const h2 = el('h2', 'bill-section__title', title);
    h2.id = titleId;
    text.append(h2, el('p', 'bill-section__description', description));
    head.append(badge, text);
    root.append(head);
    return { root, head };
}

/* Envio --------------------------------------------------------------------- */

// Corpo multipart do POST/PUT: parte "data" em JSON e o PDF opcional em "file"
export function billFormData({ data, file }) {
    const formData = new FormData();
    formData.append('data', new Blob([JSON.stringify(data)], { type: 'application/json' }));
    if (file) formData.append('file', file, file.name);
    return formData;
}

// Texto do alerta para um erro do envio (413 vem do limite de upload, antes do backend validar)
export function uploadErrorText(error, controller) {
    return error.status === 413 ? 'O envio passou do limite. Escolha um PDF de até 8 MB.' : controller.showError(error);
}

/* Formulário --------------------------------------------------------------- */

export function mountBillForm(container, { lookups, bill = null, onChange = () => {} }) {
    const editing = Boolean(bill);
    const consumerUnits = lookups.consumerUnits ?? [];
    // Ordenados uma vez: as opções não mudam enquanto o formulário está aberto
    const plants = (lookups.plants ?? []).slice().sort((a, b) => compareText(a.name, b.name));
    const itemTypes = (lookups.itemTypes ?? []).slice().sort((a, b) => compareText(a.name, b.name));
    const bills = lookups.bills ?? [];


    let refs;
    let lastByUnit;
    let items;
    let itemKey;
    let file;
    let dirty;

    build();
    clearErrorOnInput(container);
    container.addEventListener('input', changed);
    // Texto já avisou no "input": o "change" só importa para selects, datas, mês e checkbox
    container.addEventListener('change', (event) => {
        if (!event.target.matches('input[type="text"], textarea')) changed(event);
    });

    function changed(event) {
        // Mexer num campo sugerido o torna do usuário: a próxima troca de UC não o sobrescreve
        if (event?.target?.dataset?.suggested) {
            delete event.target.dataset.suggested;
            event.target.closest('.field')?.classList.remove('is-suggested');
        }
        dirty = true;
        refresh();
        onChange();
    }

    /* Montagem ------------------------------------------------------------- */

    function build() {
        container.replaceChildren();
        container.classList.add('bill-form');
        refs = {};
        // Última fatura de cada UC (fora a que está sendo editada), base das sugestões e do contexto.
        // Refeita a cada montagem: o registro acrescenta a fatura recém-criada à lista e chama reset()
        lastByUnit = new Map();
        bills.forEach((item) => {
            if (item.id === bill?.id) return;
            const latest = lastByUnit.get(item.consumerUnitId);
            if (!latest || item.referenceMonth > latest.referenceMonth) lastByUnit.set(item.consumerUnitId, item);
        });
        items = [];
        itemKey = 0;
        file = null;
        dirty = false;

        container.append(buildUnitSection(), buildReadingsSection(), buildItemsSection(), buildTotalSection());

        if (bill) {
            fillFromBill();
        } else {
            addItem();
        }
        renderContext();
        refresh();
    }

    function buildUnitSection() {
        const { root } = section(1, 'UC e competência', 'De qual unidade consumidora e de qual mês é a fatura.');
        const grid = el('div', 'form-grid form-grid--4');

        const ucShell = field('consumerUnitId', 'Unidade consumidora (UC)', { required: true, className: 'field--span-2' });
        refs.consumerUnit = selectInput(ucShell, 'Selecione a UC');
        fillSelect(refs.consumerUnit, 'Selecione a UC', unitGroups(), bill?.consumerUnitId);
        refs.consumerUnit.addEventListener('change', () => {
            // "Desta UC" muda com a UC: os selects de usina dos itens de compensação são remontados
            items.forEach((item) => syncItemPlant(item));
            renderContext();
            suggestFromLastBill();
        });

        const monthShell = field('referenceMonth', 'Competência', { required: true });
        // O placeholder só aparece onde não há seletor de mês (o campo vira texto livre, ex.: Firefox)
        refs.month = textInput(monthShell, { type: 'month', placeholder: 'AAAA-MM' });
        refs.month.addEventListener('change', () => checkDuplicate());

        const dueShell = field('dueDate', 'Vencimento');
        refs.dueDate = textInput(dueShell, { type: 'date' });

        grid.append(ucShell.wrapper, monthShell.wrapper, dueShell.wrapper);

        refs.context = el('p', 'bill-context');
        refs.context.setAttribute('aria-live', 'polite');
        refs.context.hidden = true;

        root.append(grid, refs.context);
        return root;
    }

    function buildReadingsSection() {
        const { root } = section(2, 'Leituras do medidor',
            'O kWh sai das leituras: (atual − anterior) × constante. Corrija à mão só quando a fatura trouxer outro valor, como na troca de medidor.');

        const grid = el('div', 'form-grid form-grid--4');
        const multiplierShell = field('meterMultiplier', 'Constante do medidor', {
            required: true, help: 'Vem do cadastro da UC.',
        });
        refs.multiplier = textInput(multiplierShell, { mask: MULTIPLIER_MASK, placeholder: '1' });
        const balanceShell = field('creditBalanceKwh', 'Saldo de créditos', { help: 'Créditos acumulados que a fatura informa.' });
        refs.creditBalance = textInput(balanceShell, { mask: KWH_MASK, suffix: 'kWh' });
        grid.append(multiplierShell.wrapper, balanceShell.wrapper);

        refs.consumption = meterRow('consumption', {
            title: 'Consumo', hint: 'Energia retirada da rede', tone: 'consumption',
            previous: 'consumptionPreviousReading', current: 'consumptionCurrentReading', override: 'consumedKwh',
            overrideLabel: 'kWh consumido',
        });
        refs.injection = meterRow('injection', {
            title: 'Injeção', hint: 'Energia que a usina da UC devolveu à rede', tone: 'injection',
            previous: 'injectionPreviousReading', current: 'injectionCurrentReading', override: 'injectedKwh',
            overrideLabel: 'kWh injetado',
        });
        refs.injectionNote = el('p', 'meter-note');

        const rows = el('div', 'meter-rows');
        rows.append(refs.consumption.root, refs.injection.root, refs.injectionNote);
        root.append(grid, rows);
        return root;
    }

    // Uma linha da régua: anterior, atual e o kWh calculado ao vivo, com a correção manual opcional
    function meterRow(key, config) {
        const root = el('div', `meter-row meter-row--${config.tone}`);
        const label = el('div', 'meter-row__label');
        label.append(el('span', 'meter-row__title', config.title), el('span', 'meter-row__hint', config.hint));

        const previousShell = field(config.previous, 'Leitura anterior', { required: true });
        const previous = textInput(previousShell, { mask: READING_MASK });
        const currentShell = field(config.current, 'Leitura atual', { required: true });
        const current = textInput(currentShell, { mask: READING_MASK });

        const arrow = icon('chevronRight', 'meter-row__arrow');

        const result = el('div', 'meter-result');
        const formula = el('span', 'meter-result__formula');
        const value = el('span', 'meter-result__value');
        const valueNumber = el('span', 'meter-result__number');
        value.append(valueNumber, el('span', 'meter-result__unit', 'kWh'));
        result.append(formula, value);

        const toggleId = `bill-${key}-override-${++uid}`;
        const toggle = el('label', 'meter-override');
        const checkbox = el('input');
        checkbox.type = 'checkbox';
        checkbox.id = toggleId;
        toggle.append(checkbox, el('span', null, 'Corrigir kWh à mão'));

        const overrideShell = field(config.override, config.overrideLabel, { required: true, className: 'meter-row__override' });
        const override = textInput(overrideShell, { mask: KWH_MASK, suffix: 'kWh' });
        overrideShell.wrapper.hidden = true;
        checkbox.addEventListener('change', () => {
            overrideShell.wrapper.hidden = !checkbox.checked;
            if (checkbox.checked && !override.value) override.value = KWH_MASK.format(computedKwh(row));
            if (checkbox.checked) override.focus();
        });

        const inputs = el('div', 'meter-row__inputs');
        inputs.append(previousShell.wrapper, arrow, currentShell.wrapper);
        const side = el('div', 'meter-row__side');
        side.append(result, toggle);

        root.append(label, inputs, side, overrideShell.wrapper);
        const row = { root, previous, current, checkbox, override, overrideShell, formula, valueNumber, result };
        return row;
    }

    function buildItemsSection() {
        const { root, head } = section(3, 'Itens da fatura',
            'Cada linha da fatura com o seu valor. Compensação de créditos leva a usina de origem, os kWh e valor negativo.');

        refs.repeatItems = el('button', 'btn btn--secondary btn--sm bill-section__action');
        refs.repeatItems.type = 'button';
        refs.repeatItems.append(icon('refresh'), el('span', null, 'Repetir itens da última fatura'));
        refs.repeatItems.hidden = true;
        refs.repeatItems.addEventListener('click', repeatLastItems);
        head.append(refs.repeatItems);

        const wrap = el('div', 'bill-items');
        wrap.dataset.field = 'items';

        const header = el('div', 'bill-items__header');
        header.setAttribute('aria-hidden', 'true');
        ['', 'Tipo', 'Usina', 'Descrição', 'kWh', 'Tarifa (R$/kWh)', 'Valor', ''].forEach((text) => header.append(el('span', null, text)));

        refs.itemList = el('div', 'bill-items__list');
        const itemsError = el('p', 'field__error');
        itemsError.dataset.fieldError = '';
        itemsError.hidden = true;

        const footer = el('div', 'bill-items__footer');
        refs.addItem = el('button', 'btn btn--secondary btn--sm');
        refs.addItem.type = 'button';
        refs.addItem.append(icon('plus'), el('span', null, 'Adicionar item'));
        refs.addItem.addEventListener('click', () => {
            const item = addItem();
            item.type.focus();
            changed();
        });
        refs.itemsTotal = el('p', 'bill-items__total');
        footer.append(refs.addItem, refs.itemsTotal);

        wrap.append(header, refs.itemList, itemsError, footer);
        root.append(wrap);
        return root;
    }

    function buildTotalSection() {
        const { root } = section(4, 'Valor, anexo e observações', 'O total a pagar como está na fatura e o PDF, se houver.');
        const grid = el('div', 'form-grid form-grid--4');

        const totalShell = field('totalAmount', 'Total da fatura', { required: true });
        refs.total = textInput(totalShell, { mask: SIGNED_MONEY_MASK, prefix: 'R$' });
        refs.totalCheck = el('p', 'bill-total-check');
        refs.totalCheck.hidden = true;
        totalShell.wrapper.insertBefore(refs.totalCheck, totalShell.wrapper.querySelector('[data-field-error]'));

        const fileShell = buildFileField();

        const notesShell = field('notes', 'Observações', { className: 'field--full' });
        refs.notes = el('textarea', 'field__input field__input--plain field__input--textarea');
        refs.notes.id = notesShell.id;
        refs.notes.rows = 3;
        refs.notes.placeholder = 'Algo fora do comum nesta fatura: troca de medidor, cobrança contestada, acordo com a distribuidora';
        refs.notes.setAttribute('aria-describedby', notesShell.describedBy);
        notesShell.control.append(refs.notes);

        grid.append(totalShell.wrapper, fileShell, notesShell.wrapper);
        root.append(grid);
        return root;
    }

    function buildFileField() {
        const wrapper = el('div', 'field field--span-3 bill-file');
        wrapper.dataset.field = 'file';
        const label = el('span', 'field__label', 'PDF da fatura');
        label.append(' ', el('span', 'field__optional', '(opcional)'));

        refs.fileInput = el('input');
        refs.fileInput.type = 'file';
        refs.fileInput.accept = '.pdf,application/pdf';
        refs.fileInput.hidden = true;
        refs.fileInput.addEventListener('change', () => {
            if (refs.fileInput.files?.[0]) setFile(refs.fileInput.files[0]);
            refs.fileInput.value = '';
        });

        refs.drop = el('button', 'bill-file__drop');
        refs.drop.type = 'button';
        const dropText = el('span', 'bill-file__text');
        dropText.append(
            el('span', 'bill-file__title', 'Arraste o PDF aqui ou clique para escolher'),
            el('span', 'bill-file__hint', editing ? 'Substitui o atual, até 8 MB' : 'Só PDF, até 8 MB'),
        );
        refs.drop.append(icon('upload', 'bill-file__icon'), dropText);
        refs.drop.addEventListener('click', () => refs.fileInput.click());
        ['dragenter', 'dragover'].forEach((type) => refs.drop.addEventListener(type, (event) => {
            event.preventDefault();
            refs.drop.classList.add('is-over');
        }));
        ['dragleave', 'drop'].forEach((type) => refs.drop.addEventListener(type, () => refs.drop.classList.remove('is-over')));
        refs.drop.addEventListener('drop', (event) => {
            event.preventDefault();
            const dropped = event.dataTransfer?.files?.[0];
            if (dropped) setFile(dropped);
        });

        refs.fileChip = el('div', 'bill-file__chip');
        refs.fileChip.hidden = true;
        refs.fileName = el('span', 'bill-file__name');
        refs.fileSize = el('span', 'bill-file__size');
        const meta = el('span', 'bill-file__meta');
        meta.append(refs.fileName, refs.fileSize);
        const replace = el('button', 'btn btn--secondary btn--sm', 'Trocar');
        replace.type = 'button';
        replace.addEventListener('click', () => refs.fileInput.click());
        const clear = el('button', 'icon-btn icon-btn--danger');
        clear.type = 'button';
        clear.innerHTML = ICONS.close;
        clear.setAttribute('aria-label', 'Remover arquivo');
        clear.dataset.tooltip = 'Remover arquivo';
        clear.addEventListener('click', () => setFile(null));
        refs.fileChip.append(icon('file', 'bill-file__type'), meta, replace, clear);

        // Edição: o PDF já anexado continua valendo se nenhum outro for escolhido
        refs.currentFile = el('p', 'bill-file__current');
        refs.currentFile.hidden = true;
        if (bill?.file) {
            refs.currentFile.append(icon('file'), el('span', null, 'Anexado: '), billFileLink(bill.id, bill.file.originalName));
            refs.currentFile.hidden = false;
        }

        const error = el('p', 'field__error');
        error.dataset.fieldError = '';
        error.hidden = true;

        // O controle fica logo abaixo do rótulo, na mesma linha do campo de total; o anexo atual vai embaixo
        wrapper.append(label, refs.fileInput, refs.drop, refs.fileChip, refs.currentFile, error);
        return wrapper;
    }

    function setFile(next) {
        file = next;
        setFieldError(container, 'file', next ? fileProblem(next) : null);
        refs.drop.hidden = Boolean(next);
        refs.fileChip.hidden = !next;
        if (next) {
            refs.fileName.textContent = next.name;
            refs.fileSize.textContent = formatSize(next.size);
        }
        changed();
    }

    function fileProblem(candidate) {
        const isPdf = candidate.type === 'application/pdf' || /\.pdf$/i.test(candidate.name);
        if (!isPdf) return 'Envie a fatura em PDF.';
        if (candidate.size > MAX_BILL_BYTES) return `O PDF tem ${formatSize(candidate.size)}; o limite é 8 MB.`;
        return null;
    }

    /* Itens ---------------------------------------------------------------- */

    function addItem(values = {}) {
        const key = ++itemKey;
        const root = el('div', 'bill-item');
        root.dataset.itemKey = String(key);

        const number = el('span', 'bill-item__number');
        number.setAttribute('aria-hidden', 'true');

        const typeShell = field('itemTypeId', 'Tipo', { required: true, hiddenLabel: true });
        const type = selectInput(typeShell, 'Selecione o tipo');
        fillSelect(type, 'Selecione o tipo', typeGroups(values.itemTypeId), values.itemTypeId);

        const plantShell = field('generationPlantId', 'Usina de origem', { hiddenLabel: true });
        const plant = selectInput(plantShell, 'Só em compensação');

        const descriptionShell = field('description', 'Descrição', { hiddenLabel: true });
        const description = textInput(descriptionShell, { maxLength: 255, placeholder: 'Como aparece na fatura' });
        description.value = values.description ?? '';

        const kwhShell = field('kwh', 'kWh', { hiddenLabel: true });
        const kwh = textInput(kwhShell, { mask: KWH_MASK, placeholder: '0' });
        kwh.value = KWH_MASK.format(toNumber(values.kwh));

        const priceShell = field('unitPrice', 'Tarifa (R$/kWh)', { hiddenLabel: true });
        const unitPrice = textInput(priceShell, { mask: UNIT_PRICE_MASK, placeholder: '0,00000000' });
        unitPrice.value = UNIT_PRICE_MASK.format(toNumber(values.unitPrice));

        const amountShell = field('amount', 'Valor', { required: true, hiddenLabel: true });
        const amount = textInput(amountShell, { mask: SIGNED_MONEY_MASK, prefix: 'R$', placeholder: '0,00' });
        amount.value = SIGNED_MONEY_MASK.format(toNumber(values.amount));
        // Compensação abate a fatura: um valor digitado sem sinal vira negativo ao sair do campo
        amount.addEventListener('blur', () => {
            const value = SIGNED_MONEY_MASK.parse(amount.value);
            if (isCompensation(item) && value > 0) {
                amount.value = SIGNED_MONEY_MASK.format(-value);
                changed();
            }
        });

        const remove = el('button', 'icon-btn icon-btn--danger bill-item__remove');
        remove.type = 'button';
        remove.innerHTML = ICONS.trash;
        remove.addEventListener('click', () => removeItem(item));

        type.addEventListener('change', () => syncItemPlant(item));

        root.append(number, typeShell.wrapper, plantShell.wrapper, descriptionShell.wrapper,
            kwhShell.wrapper, priceShell.wrapper, amountShell.wrapper, remove);
        refs.itemList.append(root);

        const item = {
            key, root, number, remove, type, plant, description, kwh, unitPrice, amount,
            shells: { itemTypeId: typeShell, generationPlantId: plantShell, description: descriptionShell, kwh: kwhShell, unitPrice: priceShell, amount: amountShell },
        };
        items.push(item);
        syncItemPlant(item, values.generationPlantId);
        renumberItems();
        return item;
    }

    function removeItem(item) {
        if (items.length === 1) return;
        const index = items.indexOf(item);
        items.splice(index, 1);
        item.root.remove();
        renumberItems();
        (items[index] ?? items[index - 1])?.type.focus();
        changed();
    }

    // Os nomes seguem a posição (items[0].amount...), como as chaves de erro do backend
    function renumberItems() {
        items.forEach((item, index) => {
            item.number.textContent = String(index + 1);
            ITEM_FIELDS.forEach((name) => { item.shells[name].wrapper.dataset.field = `items[${index}].${name}`; });
            item.remove.setAttribute('aria-label', `Remover item ${index + 1}`);
            item.remove.dataset.tooltip = items.length === 1 ? 'A fatura precisa de ao menos um item' : `Remover item ${index + 1}`;
            item.remove.setAttribute('aria-disabled', String(items.length === 1));
            item.root.setAttribute('aria-label', `Item ${index + 1}`);
            item.root.setAttribute('role', 'group');
        });
    }

    function typeOf(item) {
        return itemTypes.find((type) => String(type.id) === item.type.value) ?? null;
    }

    function isCompensation(item) {
        return typeOf(item)?.category === COMPENSATION;
    }

    // Usina só nos itens de compensação: nos demais o select fica desabilitado e vazio
    function syncItemPlant(item, selected = item.plant.value) {
        const compensation = isCompensation(item);
        item.plant.disabled = !compensation;
        fillSelect(item.plant, compensation ? 'Selecione a usina' : 'Só em compensação', compensation ? plantGroups(selected) : [], compensation ? selected : '');
        item.shells.generationPlantId.wrapper.classList.toggle('is-off', !compensation);
        item.amount.placeholder = compensation ? '-0,00' : '0,00';
        if (!compensation) setFieldError(container, item.shells.generationPlantId.wrapper.dataset.field, null);
    }

    async function repeatLastItems() {
        const last = lastBillOf(selectedUnit()?.id);
        if (!last) return;
        refs.repeatItems.disabled = true;
        try {
            const detail = await api.get(`api/energy-bills/${last.id}`);
            const blank = items.every((item) => !item.type.value && !item.amount.value);
            if (blank) {
                items.slice().forEach((item) => item.root.remove());
                items = [];
            }
            detail.items.forEach((item) => addItem({ itemTypeId: item.itemTypeId, generationPlantId: item.generationPlantId, description: item.description }));
            changed();
        } catch (error) {
            setFieldError(container, 'items', error.message);
        } finally {
            refs.repeatItems.disabled = false;
        }
    }

    /* Opções --------------------------------------------------------------- */

    // UCs ativas agrupadas pela unidade; na edição a UC da fatura entra mesmo se inativa
    function unitGroups() {
        return consumerUnitGroups(consumerUnits, { keepId: bill?.consumerUnitId ?? null });
    }

    function typeGroups(selected) {
        return CATEGORY_ORDER.map((category) => ({
            group: CATEGORY_LABELS[category],
            options: itemTypes
                .filter((type) => type.category === category && (type.isActive || String(type.id) === String(selected ?? '')))
                .map((type) => ({ value: type.id, label: type.isActive ? type.name : `${type.name} (inativo)` })),
        }));
    }

    // Usinas da própria UC primeiro; créditos também chegam de usinas de outras UCs pelo rateio
    function plantGroups() {
        const unitId = selectedUnit()?.id;
        const label = (plant) => `${plant.name} (${plant.code})${plant.isActive ? '' : ' · inativa'}`;
        return [
            { group: 'Desta UC', options: plants.filter((plant) => plant.consumerUnitId === unitId).map((plant) => ({ value: plant.id, label: label(plant) })) },
            { group: 'Outras usinas', options: plants.filter((plant) => plant.consumerUnitId !== unitId).map((plant) => ({ value: plant.id, label: label(plant) })) },
        ];
    }

    /* Sugestões e contexto -------------------------------------------------- */

    function selectedUnit() {
        return consumerUnits.find((unit) => String(unit.id) === refs.consumerUnit.value) ?? null;
    }

    // AAAA-MM (seletor nativo); onde o campo é texto livre também aceita MM/AAAA. Fora disso, null
    function selectedMonth() {
        const value = refs.month.value.trim();
        const typed = /^(0[1-9]|1[0-2])\/(\d{4})$/.exec(value);
        const iso = typed ? `${typed[2]}-${typed[1]}` : value;
        return /^\d{4}-(0[1-9]|1[0-2])$/.test(iso) ? firstDayIso(iso) : null;
    }

    function lastBillOf(unitId) {
        return unitId ? lastByUnit.get(unitId) ?? null : null;
    }

    function suggest(input, value, mask) {
        if (value === null || value === undefined) return;
        // Só preenche campo vazio ou que ainda guarda a sugestão anterior
        if (input.value && !input.dataset.suggested) return;
        input.value = mask ? mask.format(toNumber(value)) : value;
        input.dataset.suggested = 'true';
        input.closest('.field')?.classList.add('is-suggested');
    }

    function suggestFromLastBill() {
        const unit = selectedUnit();
        if (!unit || editing) {
            checkDuplicate();
            return;
        }
        const last = lastBillOf(unit.id);
        suggest(refs.multiplier, unit.meterMultiplier, MULTIPLIER_MASK);
        if (last) {
            suggest(refs.month, nextMonthIso(last.referenceMonth).slice(0, 7));
            suggest(refs.consumption.previous, last.consumptionCurrentReading, READING_MASK);
            suggest(refs.injection.previous, last.injectionCurrentReading, READING_MASK);
        }
        checkDuplicate();
    }

    // Uma fatura por UC e competência: avisa antes do envio
    function checkDuplicate() {
        const unit = selectedUnit();
        const month = selectedMonth();
        const duplicate = unit && month && bills.some((item) => item.consumerUnitId === unit.id
            && item.referenceMonth === month && item.id !== bill?.id);
        setFieldError(container, 'referenceMonth', duplicate ? `Já existe uma fatura desta UC em ${formatMonth(month)}.` : null);
        return Boolean(duplicate);
    }

    function renderContext() {
        const unit = selectedUnit();
        refs.context.hidden = !unit;
        refs.repeatItems.hidden = true;
        if (!unit) return;
        const last = lastBillOf(unit.id);
        const parts = [unit.unitName, unit.installationNumber ? `instalação ${unit.installationNumber}` : null, unit.distributorName]
            .filter(Boolean);
        refs.context.replaceChildren(icon('plug', 'bill-context__icon'));
        const text = el('span');
        text.append(el('strong', null, parts.join(' · ')));
        if (last) {
            text.append(`. Última fatura em ${formatMonth(last.referenceMonth)}, leitura atual de consumo ${formatKwh(last.consumptionCurrentReading)}.`);
            refs.repeatItems.hidden = false;
        } else {
            text.append('. Primeira fatura desta UC no sistema.');
        }
        refs.context.append(text);
    }

    /* Valores ao vivo ------------------------------------------------------- */

    // Injeção: só quando a UC tem usina ativa em operação na competência (null = ainda sem UC ou mês)
    function injectionRequired() {
        const unit = selectedUnit();
        const month = selectedMonth();
        if (!unit || !month) return null;
        return plants.some((plant) => plant.consumerUnitId === unit.id && plant.isActive && isOperatingIn(plant, month));
    }

    function computedKwh(row) {
        const previous = READING_MASK.parse(row.previous.value);
        const current = READING_MASK.parse(row.current.value);
        const multiplier = MULTIPLIER_MASK.parse(refs.multiplier.value);
        if (previous === null || current === null || multiplier === null) return null;
        return round((current - previous) * multiplier, 3);
    }

    function rowKwh(row) {
        return row.checkbox.checked ? KWH_MASK.parse(row.override.value) : computedKwh(row);
    }

    function renderMeter(row) {
        const previous = READING_MASK.parse(row.previous.value);
        const current = READING_MASK.parse(row.current.value);
        const multiplier = MULTIPLIER_MASK.parse(refs.multiplier.value);
        const kwh = computedKwh(row);
        const backwards = kwh !== null && kwh < 0;

        row.result.classList.toggle('is-invalid', backwards);
        row.result.classList.toggle('is-empty', kwh === null);
        row.result.classList.toggle('is-overridden', row.checkbox.checked);
        if (kwh === null) {
            row.formula.textContent = 'Preencha as leituras e a constante';
            row.valueNumber.textContent = '–';
        } else if (backwards) {
            row.formula.textContent = 'A leitura atual está menor que a anterior';
            row.valueNumber.textContent = '–';
        } else {
            row.formula.textContent = `(${formatKwh(current)} − ${formatKwh(previous)}) × ${formatKwh(multiplier)}`;
            row.valueNumber.textContent = formatKwh(kwh);
        }
        if (row.checkbox.checked) {
            row.formula.textContent = kwh === null || backwards ? 'Valor corrigido à mão' : `Calculado: ${formatKwh(kwh)} kWh · corrigido à mão`;
            row.valueNumber.textContent = formatKwh(KWH_MASK.parse(row.override.value));
        }
    }

    function itemsSum() {
        return round(items.reduce((total, item) => {
            const type = typeOf(item);
            const value = SIGNED_MONEY_MASK.parse(item.amount.value);
            return type?.countsInTotal && value !== null ? total + value : total;
        }, 0), 2);
    }

    function compensatedKwh() {
        return round(items.reduce((total, item) => {
            const value = KWH_MASK.parse(item.kwh.value);
            return isCompensation(item) && value !== null ? total + value : total;
        }, 0), 3);
    }

    function refresh() {
        const required = injectionRequired();
        refs.injection.root.hidden = required !== true;
        refs.injectionNote.hidden = required === true;
        refs.injectionNote.textContent = required === null
            ? 'Escolha a UC e a competência: as leituras de injeção aparecem quando a UC tem usina em operação no mês.'
            : 'Sem usina em operação nesta UC na competência: a fatura não tem leituras de injeção.';

        renderMeter(refs.consumption);
        renderMeter(refs.injection);

        const sum = itemsSum();
        const total = SIGNED_MONEY_MASK.parse(refs.total.value);
        const hasAmounts = items.some((item) => item.amount.value);
        refs.itemsTotal.replaceChildren('Itens que somam no total: ', el('strong', null, formatMoney(sum)));
        refs.totalCheck.hidden = total === null || !hasAmounts;
        if (total !== null && hasAmounts) {
            const difference = round(total - sum, 2);
            const matches = Math.abs(difference) < 0.005;
            refs.totalCheck.className = `bill-total-check${matches ? ' is-ok' : ' is-off'}`;
            refs.totalCheck.textContent = matches
                ? 'Bate com a soma dos itens.'
                : `Difere da soma dos itens em ${formatMoney(difference)}. O total é gravado como informado.`;
        }
    }

    /* Edição ---------------------------------------------------------------- */

    function fillFromBill() {
        refs.month.value = bill.referenceMonth.slice(0, 7);
        refs.dueDate.value = bill.dueDate ?? '';
        refs.multiplier.value = MULTIPLIER_MASK.format(toNumber(bill.meterMultiplier));
        refs.creditBalance.value = KWH_MASK.format(toNumber(bill.creditBalanceKwh));
        refs.total.value = SIGNED_MONEY_MASK.format(toNumber(bill.totalAmount));
        refs.notes.value = bill.notes ?? '';

        fillMeter(refs.consumption, bill.consumptionPreviousReading, bill.consumptionCurrentReading, bill.consumedKwh);
        fillMeter(refs.injection, bill.injectionPreviousReading, bill.injectionCurrentReading, bill.injectedKwh);

        bill.items.forEach((item) => addItem(item));
        if (!bill.items.length) addItem();
    }

    // kWh gravado diferente do cálculo pelas leituras: a fatura tinha correção manual
    function fillMeter(row, previous, current, kwh) {
        row.previous.value = READING_MASK.format(toNumber(previous));
        row.current.value = READING_MASK.format(toNumber(current));
        const computed = computedKwh(row);
        const stored = toNumber(kwh);
        if (stored !== null && computed !== null && Math.abs(stored - computed) > 0.0005) {
            row.checkbox.checked = true;
            row.overrideShell.wrapper.hidden = false;
            row.override.value = KWH_MASK.format(stored);
        }
    }

    /* Coleta e erros -------------------------------------------------------- */

    function collect() {
        clearFieldErrors(container);
        const errors = [];
        const fail = (name, message) => errors.push([name, message]);

        const unit = selectedUnit();
        const month = selectedMonth();
        if (!unit) fail('consumerUnitId', 'Selecione a UC da fatura.');
        if (!month) {
            fail('referenceMonth', refs.month.value.trim()
                ? 'Informe a competência no formato AAAA-MM (ex.: 2026-03).'
                : 'Informe a competência da fatura.');
        } else if (checkDuplicate()) fail('referenceMonth', `Já existe uma fatura desta UC em ${formatMonth(month)}.`);

        const multiplier = MULTIPLIER_MASK.parse(refs.multiplier.value);
        if (multiplier === null) fail('meterMultiplier', 'Informe a constante do medidor.');
        else if (multiplier <= 0) fail('meterMultiplier', 'A constante deve ser maior que zero.');

        const readMeter = (row, names, label) => {
            const previous = READING_MASK.parse(row.previous.value);
            const current = READING_MASK.parse(row.current.value);
            if (previous === null) fail(names.previous, `Informe a leitura anterior de ${label}.`);
            if (current === null) fail(names.current, `Informe a leitura atual de ${label}.`);
            if (previous !== null && current !== null && current < previous) {
                fail(names.current, `A leitura atual de ${label} não pode ser menor que a anterior.`);
            }
            let kwh = null;
            if (row.checkbox.checked) {
                kwh = KWH_MASK.parse(row.override.value);
                if (kwh === null) fail(names.override, 'Informe o kWh corrigido ou desmarque a correção.');
            }
            return { previous, current, kwh };
        };

        const consumption = readMeter(refs.consumption,
            { previous: 'consumptionPreviousReading', current: 'consumptionCurrentReading', override: 'consumedKwh' }, 'consumo');
        const injection = injectionRequired() === true
            ? readMeter(refs.injection,
                { previous: 'injectionPreviousReading', current: 'injectionCurrentReading', override: 'injectedKwh' }, 'injeção')
            : { previous: null, current: null, kwh: null };

        const total = SIGNED_MONEY_MASK.parse(refs.total.value);
        if (total === null) fail('totalAmount', 'Informe o valor total da fatura.');

        const pairs = new Set();
        const payloadItems = items.map((item, index) => {
            const prefix = `items[${index}]`;
            const type = typeOf(item);
            const compensation = type?.category === COMPENSATION;
            const plantId = compensation && item.plant.value ? Number(item.plant.value) : null;
            const kwh = KWH_MASK.parse(item.kwh.value);
            const unitPrice = UNIT_PRICE_MASK.parse(item.unitPrice.value);
            const amount = SIGNED_MONEY_MASK.parse(item.amount.value);

            if (!type) fail(`${prefix}.itemTypeId`, 'Selecione o tipo do item.');
            if (amount === null) fail(`${prefix}.amount`, 'Informe o valor do item.');
            if (compensation) {
                if (!plantId) fail(`${prefix}.generationPlantId`, 'Informe a usina de origem dos créditos.');
                if (kwh === null) fail(`${prefix}.kwh`, 'Informe os kWh compensados.');
                if (amount !== null && amount > 0) fail(`${prefix}.amount`, 'Em compensação o valor é zero ou negativo.');
            }
            if (unitPrice !== null && kwh === null) fail(`${prefix}.kwh`, 'Informe os kWh para informar a tarifa.');
            if (type) {
                const pair = `${type.id}/${plantId}`;
                if (pairs.has(pair)) fail(`${prefix}.itemTypeId`, plantId ? 'Este tipo já foi informado para esta usina.' : 'Este tipo de item já foi informado.');
                pairs.add(pair);
            }

            return {
                itemTypeId: type?.id ?? null,
                generationPlantId: plantId,
                description: item.description.value.trim() || null,
                kwh,
                unitPrice,
                amount,
            };
        });

        if (file) {
            const problem = fileProblem(file);
            if (problem) fail('file', problem);
        }

        if (errors.length) {
            errors.forEach(([name, message]) => setFieldError(container, name, message));
            focusFirstInvalid();
            return null;
        }

        return {
            file,
            data: {
                consumerUnitId: unit.id,
                referenceMonth: month,
                dueDate: refs.dueDate.value || null,
                meterMultiplier: multiplier,
                consumptionPreviousReading: consumption.previous,
                consumptionCurrentReading: consumption.current,
                injectionPreviousReading: injection.previous,
                injectionCurrentReading: injection.current,
                consumedKwh: consumption.kwh,
                injectedKwh: injection.kwh,
                creditBalanceKwh: KWH_MASK.parse(refs.creditBalance.value),
                totalAmount: total,
                notes: refs.notes.value.trim() || null,
                items: payloadItems,
            },
        };
    }

    function focusFirstInvalid() {
        const target = container.querySelector('.is-invalid input:not([type="file"]), .is-invalid select, .is-invalid textarea, .is-invalid button');
        target?.focus();
        target?.closest('.field, .bill-items')?.scrollIntoView({ block: 'center', behavior: 'smooth' });
    }

    // Erros de regra chegam só com a mensagem: o texto aponta o campo ("Item 2: ...", "leitura atual de consumo")
    function fieldForMessage(message) {
        const item = /^Item (\d+):\s*(.+)$/.exec(message);
        if (item) {
            const index = Number(item[1]) - 1;
            const text = item[2];
            const name = /usina/i.test(text) ? 'generationPlantId'
                : /tarifa/i.test(text) ? 'unitPrice'
                    : /kWh/i.test(text) ? 'kwh'
                        : /valor/i.test(text) ? 'amount'
                            : 'itemTypeId';
            return [`items[${index}].${name}`, text];
        }
        const rules = [
            [/leitura atual de consumo/i, 'consumptionCurrentReading'],
            [/leitura atual de injeção/i, 'injectionCurrentReading'],
            [/leituras de injeção/i, 'injectionCurrentReading'],
            [/kWh injetado/i, 'injectedKwh'],
            [/kWh calculado/i, 'consumptionCurrentReading'],
            [/competência/i, 'referenceMonth'],
            [/\bUC\b/, 'consumerUnitId'],
            [/arquivo|PDF/i, 'file'],
        ];
        const match = rules.find(([pattern]) => pattern.test(message));
        return match ? [match[1], message] : null;
    }

    function showError(error) {
        const unmatched = new Set();
        // Campo inexistente ou escondido (injeção sem usina na conta do front): a mensagem vai para o alerta
        const mark = (name, message, alertText = message) => {
            const shell = container.querySelector(`[data-field="${name}"]`);
            if (!shell || shell.closest('[hidden]')) unmatched.add(alertText);
            if (shell) setFieldError(container, name, message);
        };
        const fields = Object.entries(error.fields ?? {});
        fields.forEach(([name, message]) => mark(name, message));
        if (!fields.length) {
            const target = fieldForMessage(error.message ?? '');
            if (target) mark(target[0], target[1], error.message);
            else unmatched.add(error.message);
        }
        focusFirstInvalid();
        return unmatched.size ? [...unmatched].join(' ') : null;
    }

    /* Resumo ---------------------------------------------------------------- */

    function summary() {
        const unit = selectedUnit();
        const month = selectedMonth();
        const required = injectionRequired();
        const checks = [
            Boolean(unit),
            Boolean(month),
            MULTIPLIER_MASK.parse(refs.multiplier.value) !== null,
            READING_MASK.parse(refs.consumption.previous.value) !== null,
            READING_MASK.parse(refs.consumption.current.value) !== null,
            SIGNED_MONEY_MASK.parse(refs.total.value) !== null,
            items.some((item) => item.type.value && item.amount.value),
            ...(required ? [
                READING_MASK.parse(refs.injection.previous.value) !== null,
                READING_MASK.parse(refs.injection.current.value) !== null,
            ] : []),
        ];
        const filledItems = items.filter((item) => item.type.value);
        return {
            unitName: unit?.unitName ?? null,
            consumerUnitName: unit?.name ?? null,
            month,
            dueDate: refs.dueDate.value || null,
            consumedKwh: rowKwh(refs.consumption),
            injectedKwh: required ? rowKwh(refs.injection) : null,
            injectionRequired: required,
            compensatedKwh: compensatedKwh(),
            itemCount: filledItems.length,
            itemsLabel: plural(filledItems.length, 'item', 'itens'),
            itemsSum: itemsSum(),
            totalAmount: SIGNED_MONEY_MASK.parse(refs.total.value),
            fileName: file?.name ?? bill?.file?.originalName ?? null,
            done: checks.filter(Boolean).length,
            needed: checks.length,
        };
    }

    return {
        collect,
        showError,
        summary,
        isDirty: () => dirty,
        reset() {
            build();
            onChange();
        },
        focus: () => refs.consumerUnit.focus(),
    };
}
