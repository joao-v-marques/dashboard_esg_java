/* ==========================================================================
   settings.js — Energia › Configurações (EMPLOYEE_ENERGY e acima).

   CRUD dos cadastros de que o módulo depende, no mesmo controlador das outras
   telas de Configurações (js/settings/settings-page.js): unidades
   consumidoras, usinas, fontes de energia e tipos de item da fatura. Unidades
   (select da UC) e faturas (coluna "Em uso") são carregadas à parte.

   As usinas têm a ação "Rateio de créditos": histórico por vigência e o
   cadastro de um rateio novo, que encerra o vigente na véspera do início
   (POST /api/energy-generation-plants/{id}/credit-allocations).
   ========================================================================== */

import { initSettingsPage } from '../settings/settings-page.js';
import { primaryCell, statusBadge, tag } from '../settings/sections.js';
import { api } from '../api.js';
import { ICONS } from '../icons.js';
import { openCustomModal, mountFormFields } from '../modal.js';
import { toast, setFieldError } from '../ui.js';
import { formatDay, todayIso } from '../format.js';
import { field, textInput, fillSelect } from './bill-form.js';
import {
    CATEGORY_LABELS, CATEGORY_ORDER, CONNECTION_LABELS, CAPACITY_MASK, MULTIPLIER_MASK, PERCENT_MASK,
    formatKwh, formatPercent, plural, toNumber, el, compareText, loadingBlock, consumerUnitGroups,
} from './energy-format.js';

const capitalize = (text) => text.charAt(0).toUpperCase() + text.slice(1);
const byName = (a, b) => compareText(a.name, b.name);

// Mensagens com a concordância do cadastro ("UC cadastrada", "Tipo de item cadastrado")
function messages(singular, feminine) {
    const o = feminine ? 'a' : 'o';
    const none = feminine ? 'Nenhuma' : 'Nenhum';
    return {
        created: `${capitalize(singular)} cadastrad${o} com sucesso.`,
        updated: `${capitalize(singular)} atualizad${o} com sucesso.`,
        deactivated: `${capitalize(singular)} desativad${o}.`,
        reactivated: `${capitalize(singular)} reativad${o}.`,
        empty: `${none} ${singular} cadastrad${o}`,
        emptyInactive: `${none} ${singular} inativ${o}`,
        emptyActive: `${none} ${singular} ativ${o}`,
    };
}

const YES_NO = [{ value: 'true', label: 'Sim' }, { value: 'false', label: 'Não' }];

/* "Em uso" ------------------------------------------------------------------ */

// Contagem por id (ex.: faturas por UC), feita uma vez por lista carregada: a coluna é refeita a cada busca
const countCache = new WeakMap();

function countBy(rows, key) {
    if (!countCache.has(rows)) countCache.set(rows, new Map());
    const byKey = countCache.get(rows);
    if (!byKey.has(key)) {
        const counts = new Map();
        rows.forEach((row) => counts.set(row[key], (counts.get(row[key]) ?? 0) + 1));
        byKey.set(key, counts);
    }
    return byKey.get(key);
}

// Partes do uso ("2 usinas e 14 faturas"); null enquanto os dados de apoio não chegam
function usageParts(counts) {
    if (counts === null) return null;
    return counts.filter(([count]) => count > 0).map(([count, one, many]) => plural(count, one, many));
}

function usageCell(parts) {
    const cell = el('span', 'usage');
    if (parts === null) {
        cell.classList.add('usage--idle');
        cell.textContent = '–';
    } else if (!parts.length) {
        cell.classList.add('usage--none');
        cell.textContent = 'Sem uso';
    } else {
        cell.textContent = parts.join(' e ');
    }
    return cell;
}

// Texto da confirmação de desativar: onde some e o que continua valendo
function deactivateText(pronoun, where, parts) {
    const keep = parts?.length ? ` Continua no histórico de ${parts.join(' e ')}.` : '';
    return `${capitalize(pronoun)} deixa de aparecer ${where}.${keep} Você pode reativar quando quiser.`;
}

/* Unidades consumidoras ----------------------------------------------------- */

function consumerUnitUsage(row, ctx) {
    const bills = ctx.extras.bills;
    if (!bills) return null;
    const plants = countBy(ctx.store.usinas ?? [], 'consumerUnitId').get(row.id) ?? 0;
    const billCount = countBy(bills, 'consumerUnitId').get(row.id) ?? 0;
    return usageParts([[plants, 'usina', 'usinas'], [billCount, 'fatura', 'faturas']]);
}

const consumerUnitsSection = {
    id: 'ucs',
    title: 'Unidades consumidoras',
    navDescription: 'Medidores com fatura própria',
    description: 'Cada UC é um medidor da distribuidora, com fatura mensal própria. A constante do medidor multiplica a diferença das leituras.',
    icon: 'plug',
    endpoint: 'api/energy-consumer-units',
    singular: 'UC',
    plural: 'UCs',
    newLabel: 'Nova UC',
    modalSize: 'lg',
    searchPlaceholder: 'Buscar por UC, unidade, instalação ou distribuidora',
    messages: messages('UC', true),

    displayName: (row) => row.name,
    searchText: (row) => [row.name, row.unitName, row.installationNumber, row.distributorName].join(' '),

    columns: (ctx) => [
        { label: 'UC', render: (row) => primaryCell({ title: row.name, subtitle: row.unitName }) },
        {
            label: 'Instalação',
            render: (row) => primaryCell({ title: row.installationNumber ?? '–', subtitle: row.distributorName }),
        },
        { label: 'Ligação', className: 'col-nowrap', render: (row) => CONNECTION_LABELS[row.connectionType] ?? row.connectionType },
        { label: 'Constante', className: 'col-num', render: (row) => formatKwh(row.meterMultiplier) },
        { label: 'Em uso', className: 'col-nowrap', render: (row) => usageCell(consumerUnitUsage(row, ctx)) },
        { label: 'Status', render: statusBadge },
    ],

    formDescription: (mode) => (mode === 'create'
        ? 'Cadastre a UC como aparece na fatura da distribuidora.'
        : 'A constante vale para as próximas faturas; as já lançadas guardam a da época.'),

    formFields: (ctx) => [
        {
            name: 'unitId', label: 'Unidade', type: 'select', required: true, valueType: 'number',
            options: (ctx.extras.units ?? []).slice().sort(byName).map((unit) => ({ value: unit.id, label: unit.name })),
            placeholder: ctx.extras.units ? 'Selecione...' : 'Carregando unidades...',
        },
        { name: 'name', label: 'Nome da UC', required: true, maxLength: 150, placeholder: 'Ex.: Sede administrativa', autocomplete: 'off' },
        { name: 'installationNumber', label: 'Nº da instalação', maxLength: 30, placeholder: 'Como na fatura', autocomplete: 'off' },
        { name: 'distributorName', label: 'Distribuidora', maxLength: 150, placeholder: 'Ex.: Copel', autocomplete: 'off' },
        {
            name: 'connectionType', label: 'Tipo de ligação', type: 'select', required: true,
            options: Object.entries(CONNECTION_LABELS).map(([value, label]) => ({ value, label })),
        },
        {
            name: 'meterMultiplier', label: 'Constante do medidor', required: true, mask: MULTIPLIER_MASK, placeholder: '1',
            help: 'Na fatura como "constante" ou "fator de multiplicação". Sem ela, use 1.',
            validate: (value) => (value > 0 ? null : 'A constante deve ser maior que zero.'),
        },
    ],

    valuesFrom: (row) => ({
        unitId: row.unitId,
        name: row.name,
        installationNumber: row.installationNumber,
        distributorName: row.distributorName,
        connectionType: row.connectionType,
        meterMultiplier: toNumber(row.meterMultiplier),
    }),
    toPayload: (data) => data,

    deactivateEffect: (row, ctx) => deactivateText('ela', 'no lançamento de faturas e nos cadastros de usina e rateio', consumerUnitUsage(row, ctx)),
    reactivateEffect: 'Ela volta a aparecer no lançamento de faturas e nos cadastros de usina e rateio.',
    editBlockedReason: () => null,
    toggleBlockedReason: () => null,
};

/* Usinas -------------------------------------------------------------------- */

function plantUsage(row, ctx) {
    const records = ctx.extras.records;
    if (!records) return null;
    return usageParts([[countBy(records, 'generationPlantId').get(row.id) ?? 0, 'leitura', 'leituras']]);
}

const plantsSection = {
    id: 'usinas',
    title: 'Usinas',
    navDescription: 'Geração própria e rateio',
    description: 'Usinas instaladas numa UC. A inauguração define a partir de quando a fatura exige as leituras de injeção; o rateio diz para quais UCs vão os créditos.',
    icon: 'sun',
    endpoint: 'api/energy-generation-plants',
    singular: 'usina',
    plural: 'usinas',
    newLabel: 'Nova usina',
    modalSize: 'lg',
    searchPlaceholder: 'Buscar por usina, código, UC ou fonte',
    messages: messages('usina', true),

    displayName: (row) => `${row.name} (${row.code})`,
    searchText: (row) => [row.name, row.code, row.consumerUnitName, row.sourceTypeName].join(' '),

    columns: (ctx) => [
        { label: 'Usina', render: (row) => primaryCell({ title: row.name, subtitle: row.code }) },
        { label: 'UC', render: (row) => row.consumerUnitName },
        {
            label: 'Fonte',
            render: (row) => primaryCell({ title: row.sourceTypeName, tags: row.isRenewable ? [tag('Renovável')] : [] }),
        },
        {
            label: 'Potência', className: 'col-num',
            render: (row) => (row.installedCapacityKwp === null ? '–' : `${formatKwh(row.installedCapacityKwp)} kWp`),
        },
        { label: 'Inauguração', className: 'col-nowrap', render: (row) => (row.commissioningDate ? formatDay(row.commissioningDate) : '–') },
        { label: 'Em uso', className: 'col-nowrap', render: (row) => usageCell(plantUsage(row, ctx)) },
        { label: 'Status', render: statusBadge },
    ],

    formDescription: (mode) => (mode === 'create'
        ? 'Depois de cadastrar, defina em "Rateio de créditos" para quais UCs vão os créditos.'
        : 'Mudar a UC ou a inauguração muda quais faturas exigem leituras de injeção daqui em diante.'),

    // Na edição, a UC e a fonte atuais continuam na lista mesmo inativas (marcadas), como na fatura
    formFields: (ctx, mode, row = null) => [
        { name: 'name', label: 'Nome da usina', required: true, maxLength: 150, placeholder: 'Ex.: Usina solar do galpão', autocomplete: 'off' },
        { name: 'code', label: 'Código', required: true, maxLength: 20, placeholder: 'Ex.: UFV-01', autocomplete: 'off' },
        {
            name: 'consumerUnitId', label: 'UC onde está instalada', type: 'select', required: true, valueType: 'number',
            options: consumerUnitGroups(ctx.store.ucs ?? [], { keepId: row?.consumerUnitId ?? null }),
        },
        {
            name: 'sourceTypeId', label: 'Fonte de energia', type: 'select', required: true, valueType: 'number',
            options: (ctx.store.fontes ?? []).filter((source) => source.isActive || source.id === row?.sourceTypeId).sort(byName)
                .map((source) => {
                    const label = source.isRenewable ? `${source.name} (renovável)` : source.name;
                    return { value: source.id, label: source.isActive ? label : `${label} (inativa)` };
                }),
        },
        { name: 'installedCapacityKwp', label: 'Potência instalada', mask: CAPACITY_MASK, suffix: 'kWp', placeholder: '0,00' },
        {
            name: 'commissioningDate', label: 'Inauguração', type: 'date', max: todayIso(), maxMessage: 'A inauguração não pode ser futura.',
            help: 'Sem data, a usina conta como em operação desde sempre.',
        },
    ],

    valuesFrom: (row) => ({
        name: row.name,
        code: row.code,
        consumerUnitId: row.consumerUnitId,
        sourceTypeId: row.sourceTypeId,
        installedCapacityKwp: toNumber(row.installedCapacityKwp),
        commissioningDate: row.commissioningDate,
    }),
    toPayload: (data) => ({ ...data, code: data.code.toUpperCase() }),

    extraActions: (row, ctx) => [{ icon: 'split', label: 'Rateio de créditos', onClick: () => openAllocations(row, ctx) }],

    deactivateEffect: (row, ctx) => deactivateText('ela', 'na compensação das faturas, na grade de geração e no rateio', plantUsage(row, ctx)),
    reactivateEffect: 'Ela volta a aparecer na compensação das faturas e na grade de geração. A UC e a fonte precisam estar ativas.',
    editBlockedReason: () => null,
    toggleBlockedReason: () => null,
};

/* Rateio de créditos --------------------------------------------------------- */

// As linhas do rateio entram juntas por vigência: uma versão = mesmo validFrom
function groupVersions(rows) {
    const versions = new Map();
    rows.forEach((row) => {
        if (!versions.has(row.validFrom)) {
            versions.set(row.validFrom, {
                validFrom: row.validFrom,
                validUntil: row.validUntil,
                isCurrent: row.isCurrent,
                notes: row.notes,
                insertedByName: row.insertedByName,
                beneficiaries: [],
            });
        }
        versions.get(row.validFrom).beneficiaries.push({
            consumerUnitId: row.beneficiaryConsumerUnitId,
            name: row.beneficiaryConsumerUnitName,
            percentage: toNumber(row.percentage),
        });
    });
    return [...versions.values()]
        .map((version) => ({ ...version, beneficiaries: version.beneficiaries.sort((a, b) => b.percentage - a.percentage) }))
        .sort((a, b) => b.validFrom.localeCompare(a.validFrom));
}

function percentTotal(beneficiaries) {
    return Math.round(beneficiaries.reduce((total, item) => total + (item.percentage ?? 0), 0) * 100) / 100;
}

function shareBars(beneficiaries) {
    const list = el('ul', 'share-list');
    beneficiaries.forEach((item) => {
        const row = el('li', 'share-list__item');
        const head = el('div', 'share-list__head');
        head.append(el('span', 'share-list__name', item.name), el('span', 'share-list__value', formatPercent(item.percentage)));
        const bar = el('span', 'share-list__bar');
        const fill = el('span', 'share-list__fill');
        fill.style.width = `${Math.min(100, item.percentage)}%`;
        bar.append(fill);
        bar.setAttribute('aria-hidden', 'true');
        row.append(head, bar);
        list.append(row);
    });
    const rest = Math.round((100 - percentTotal(beneficiaries)) * 100) / 100;
    if (rest > 0) {
        const row = el('li', 'share-list__item share-list__item--rest');
        const head = el('div', 'share-list__head');
        head.append(el('span', 'share-list__name', 'Não rateado'), el('span', 'share-list__value', formatPercent(rest)));
        row.append(head);
        list.append(row);
    }
    return list;
}

function periodText(version) {
    return version.validUntil
        ? `${formatDay(version.validFrom)} a ${formatDay(version.validUntil)}`
        : `Desde ${formatDay(version.validFrom)}`;
}

function currentBlock(current) {
    const box = el('section', 'allocation-block');
    const head = el('header', 'allocation-block__head');
    head.append(el('h3', 'allocation-block__title', 'Rateio vigente'));
    if (current) head.append(el('span', 'badge badge--success', periodText(current)));
    box.append(head);
    if (!current) {
        box.append(el('p', 'allocation-block__empty', 'Nenhum rateio cadastrado. Cadastre abaixo o rateio registrado na distribuidora.'));
        return box;
    }
    box.append(shareBars(current.beneficiaries));
    const meta = [current.insertedByName ? `Cadastrado por ${current.insertedByName}` : null, current.notes].filter(Boolean);
    if (meta.length) box.append(el('p', 'allocation-block__meta', meta.join('. ')));
    return box;
}

function historyBlock(versions) {
    const details = el('details', 'allocation-history');
    details.append(el('summary', 'allocation-history__summary', `Rateios anteriores (${versions.length})`));
    const list = el('ol', 'allocation-history__list');
    versions.forEach((version) => {
        const item = el('li', 'allocation-history__item');
        item.append(
            el('span', 'allocation-history__period', periodText(version)),
            el('span', 'allocation-history__shares', version.beneficiaries.map((b) => `${b.name} ${formatPercent(b.percentage)}`).join(' · ')),
        );
        if (version.notes) item.append(el('span', 'allocation-history__notes', version.notes));
        list.append(item);
    });
    details.append(list);
    return details;
}

function nextDayIso(iso) {
    const [year, month, day] = iso.split('-').map(Number);
    const date = new Date(Date.UTC(year, month - 1, day + 1));
    return date.toISOString().slice(0, 10);
}

// Linha de beneficiária: UC + percentual, com o mesmo [data-field] que o backend usa nos erros
function beneficiaryRow(groups, values = {}, onChange) {
    const row = el('div', 'beneficiary');

    const ucShell = field('consumerUnitId', 'UC beneficiária', { required: true, hiddenLabel: true, className: 'beneficiary__uc' });
    const select = el('select', 'field__input field__input--plain field__input--select');
    select.id = ucShell.id;
    select.setAttribute('aria-describedby', ucShell.describedBy);
    ucShell.control.append(select);
    fillSelect(select, 'Selecione a UC...', groups, values.consumerUnitId);

    const percentShell = field('percentage', 'Percentual', { required: true, hiddenLabel: true, className: 'beneficiary__percent' });
    const input = textInput(percentShell, { mask: PERCENT_MASK, suffix: '%', placeholder: '0,00' });
    input.value = values.percentage ? PERCENT_MASK.format(values.percentage) : '';

    const remove = el('button', 'icon-btn icon-btn--danger beneficiary__remove');
    remove.type = 'button';
    remove.innerHTML = ICONS.trash;

    row.append(ucShell.wrapper, percentShell.wrapper, remove);
    row.addEventListener('input', onChange);
    row.addEventListener('change', onChange);

    return {
        node: row,
        select,
        remove,
        read: () => ({ consumerUnitId: select.value ? Number(select.value) : null, percentage: PERCENT_MASK.parse(input.value) }),
        renumber(index) {
            ucShell.wrapper.dataset.field = `beneficiaries[${index}].consumerUnitId`;
            percentShell.wrapper.dataset.field = `beneficiaries[${index}].percentage`;
            remove.setAttribute('aria-label', `Remover a UC beneficiária ${index + 1}`);
        },
    };
}

function openAllocations(plant, ctx) {
    return openCustomModal({
        title: 'Rateio de créditos',
        description: `${plant.name} · instalada em ${plant.consumerUnitName}. Percentual da sobra de créditos que vai para cada UC, como cadastrado na distribuidora.`,
        iconName: 'split',
        size: 'lg',
        render: async ({ body, footer, form, alert, finish, setBusy, showAlert, makeButton, setButtonBusy }) => {
            body.classList.add('allocation-body');
            const loading = loadingBlock(2);
            body.append(loading);

            const cancel = makeButton('Fechar', 'secondary');
            const submit = makeButton('Cadastrar rateio', 'primary', 'submit');
            submit.disabled = true;
            cancel.addEventListener('click', () => finish(false));
            footer.append(cancel, submit);

            let versions;
            try {
                versions = groupVersions(await api.get(`api/energy-generation-plants/${plant.id}/credit-allocations`));
            } catch (error) {
                loading.remove();
                showAlert(error.message);
                return;
            }
            loading.remove();

            const current = versions.find((version) => version.isCurrent) ?? null;
            const previous = versions.filter((version) => !version.isCurrent);
            body.append(currentBlock(current));
            if (previous.length) body.append(historyBlock(previous));

            /* Novo rateio */
            const minDate = current ? nextDayIso(current.validFrom) : null;
            const section = el('section', 'allocation-block allocation-block--form');
            const head = el('header', 'allocation-block__head');
            head.append(el('h3', 'allocation-block__title', current ? 'Novo rateio' : 'Primeiro rateio'));
            section.append(head);
            if (current) {
                section.append(el('p', 'allocation-block__meta',
                    'Começa com as UCs do rateio vigente; ajuste o que mudou. O vigente é encerrado na véspera do início.'));
            }

            const fields = mountFormFields(form, {
                fields: [
                    {
                        name: 'validFrom', label: 'Início da vigência', type: 'date', required: true,
                        help: minDate ? `A partir de ${formatDay(minDate)}.` : 'Data em que o rateio passou a valer na distribuidora.',
                        validate: (value) => (minDate && value < minDate ? `O início deve ser a partir de ${formatDay(minDate)}.` : null),
                    },
                    { name: 'notes', label: 'Observações', type: 'textarea', rows: 2, placeholder: 'Ex.: protocolo do pedido na distribuidora' },
                ],
                alert,
            });

            const list = el('div', 'beneficiaries');
            const listHead = el('div', 'beneficiaries__head');
            listHead.append(el('span', null, 'UC beneficiária'), el('span', null, 'Percentual'));
            list.append(listHead);
            const rowsBox = el('div', 'beneficiaries__rows');
            list.append(rowsBox);

            const add = el('button', 'btn btn--secondary btn--sm beneficiaries__add');
            add.type = 'button';
            add.innerHTML = ICONS.plus;
            add.append(el('span', null, 'Adicionar UC'));

            const sum = el('p', 'beneficiaries__sum');
            sum.setAttribute('aria-live', 'polite');
            const tools = el('div', 'beneficiaries__tools');
            tools.append(add, sum);
            list.append(tools);

            const options = consumerUnitGroups(ctx.store.ucs ?? []);
            const rows = [];

            function refresh() {
                rows.forEach((row, index) => {
                    row.renumber(index);
                    row.remove.setAttribute('aria-disabled', String(rows.length === 1));
                });
                const total = percentTotal(rows.map((row) => row.read()));
                sum.textContent = total > 100
                    ? `Soma: ${formatPercent(total)}. Passa de 100%.`
                    : `Soma: ${formatPercent(total)}${total < 100 ? ` · não rateado: ${formatPercent(100 - total)}` : ''}`;
                sum.classList.toggle('is-over', total > 100);
                sum.classList.toggle('is-full', total === 100);
            }

            function addRow(values) {
                const row = beneficiaryRow(options, values, refresh);
                row.remove.addEventListener('click', () => {
                    if (rows.length === 1) return;
                    rows.splice(rows.indexOf(row), 1);
                    row.node.remove();
                    refresh();
                    rows[0].select.focus();
                });
                rows.push(row);
                rowsBox.append(row.node);
                refresh();
                return row;
            }

            // Pré-preenche com as UCs vigentes que ainda estão ativas
            const activeIds = new Set(options.flatMap((group) => group.options.map((option) => option.value)));
            (current?.beneficiaries ?? []).filter((item) => activeIds.has(item.consumerUnitId)).forEach((item) => addRow(item));
            if (!rows.length) addRow();
            add.addEventListener('click', () => addRow().select.focus());

            section.append(fields.grid, list);
            body.append(section);
            submit.disabled = false;

            function validateRows(values) {
                let valid = true;
                const seen = new Set();
                values.forEach((value, index) => {
                    let ucError = null;
                    let percentError = null;
                    if (!value.consumerUnitId) ucError = 'Selecione a UC.';
                    else if (seen.has(value.consumerUnitId)) ucError = 'UC repetida no rateio.';
                    seen.add(value.consumerUnitId);
                    if (value.percentage === null) percentError = 'Informe o percentual.';
                    else if (value.percentage <= 0 || value.percentage > 100) percentError = 'Entre 0,01% e 100%.';
                    setFieldError(form, `beneficiaries[${index}].consumerUnitId`, ucError);
                    setFieldError(form, `beneficiaries[${index}].percentage`, percentError);
                    if (ucError || percentError) valid = false;
                });
                if (valid && percentTotal(values) > 100) {
                    showAlert('A soma dos percentuais do rateio não pode passar de 100%.');
                    valid = false;
                }
                return valid;
            }

            form.addEventListener('submit', async (event) => {
                event.preventDefault();
                const data = fields.collect();
                const beneficiaries = rows.map((row) => row.read());
                const rowsValid = validateRows(beneficiaries);
                if (!data || !rowsValid) {
                    form.querySelector('.is-invalid input, .is-invalid select, .is-invalid textarea')?.focus();
                    return;
                }

                setBusy(true);
                cancel.disabled = true;
                setButtonBusy(submit, true, 'Cadastrando...', 'Cadastrar rateio');
                try {
                    await api.post(`api/energy-generation-plants/${plant.id}/credit-allocations`, { ...data, beneficiaries });
                    finish(true);
                    toast(`Rateio da ${plant.name} cadastrado a partir de ${formatDay(data.validFrom)}.`);
                } catch (error) {
                    setBusy(false);
                    cancel.disabled = false;
                    setButtonBusy(submit, false, 'Cadastrando...', 'Cadastrar rateio');
                    fields.showError(error);
                }
            });
        },
    }).then(() => false); // a lista de usinas não muda
}

/* Fontes de energia ---------------------------------------------------------- */

function sourceUsage(row, ctx) {
    const plants = ctx.store.usinas;
    if (!plants) return null;
    return usageParts([[countBy(plants, 'sourceTypeId').get(row.id) ?? 0, 'usina', 'usinas']]);
}

const sourcesSection = {
    id: 'fontes',
    title: 'Fontes de energia',
    navDescription: 'Solar, eólica e outras',
    description: 'A fonte de cada usina. Só a geração de fontes renováveis entra no percentual renovável dos indicadores.',
    icon: 'zap',
    endpoint: 'api/energy-source-types',
    singular: 'fonte de energia',
    plural: 'fontes de energia',
    newLabel: 'Nova fonte',
    modalSize: 'md',
    searchPlaceholder: 'Buscar por nome ou código',
    messages: messages('fonte de energia', true),

    displayName: (row) => row.name,
    searchText: (row) => `${row.name} ${row.code}`,

    columns: (ctx) => [
        { label: 'Fonte', render: (row) => primaryCell({ title: row.name, subtitle: row.code }) },
        {
            label: 'Renovável',
            render: (row) => el('span', `badge ${row.isRenewable ? 'badge--success' : 'badge--muted'}`, row.isRenewable ? 'Renovável' : 'Não renovável'),
        },
        { label: 'Em uso', className: 'col-nowrap', render: (row) => usageCell(sourceUsage(row, ctx)) },
        { label: 'Status', render: statusBadge },
    ],

    formDescription: () => 'O código identifica a fonte nos relatórios; use letras maiúsculas, sem espaços.',
    formFields: () => [
        { name: 'name', label: 'Nome', required: true, maxLength: 100, placeholder: 'Ex.: Solar fotovoltaica', autocomplete: 'off', full: true },
        { name: 'code', label: 'Código', required: true, maxLength: 30, placeholder: 'Ex.: SOLAR', autocomplete: 'off' },
        { name: 'isRenewable', label: 'Renovável', type: 'select', required: true, options: YES_NO },
    ],
    valuesFrom: (row) => ({ name: row.name, code: row.code, isRenewable: String(row.isRenewable) }),
    toPayload: (data) => ({ ...data, code: data.code.toUpperCase(), isRenewable: data.isRenewable === 'true' }),

    deactivateEffect: (row, ctx) => deactivateText('ela', 'no cadastro de usinas', sourceUsage(row, ctx)),
    reactivateEffect: 'Ela volta a aparecer no cadastro de usinas.',
    editBlockedReason: () => null,
    toggleBlockedReason: () => null,
};

/* Tipos de item da fatura ------------------------------------------------------ */

const CATEGORY_HELP = {
    CONSUMPTION: 'Energia consumida da rede (TE, TUSD).',
    COMPENSATION: 'Créditos de usina abatidos: pede a usina de origem e valor negativo.',
    ADJUSTMENT: 'Correções e devoluções de faturas anteriores.',
    CHARGE: 'Encargos e serviços: iluminação pública, multas, juros.',
};

const itemTypesSection = {
    id: 'tipos',
    title: 'Tipos de item da fatura',
    navDescription: 'Linhas cobradas e compensadas',
    description: 'Cada linha da fatura tem um tipo. A categoria define como o item entra nos indicadores; "entra no total" diz se ele soma no valor a pagar.',
    icon: 'receipt',
    endpoint: 'api/energy-bill-item-types',
    singular: 'tipo de item',
    plural: 'tipos de item',
    newLabel: 'Novo tipo de item',
    modalSize: 'md',
    searchPlaceholder: 'Buscar por nome, código ou categoria',
    messages: messages('tipo de item', false),

    displayName: (row) => row.name,
    searchText: (row) => `${row.name} ${row.code} ${CATEGORY_LABELS[row.category] ?? ''}`,

    columns: () => [
        { label: 'Tipo', render: (row) => primaryCell({ title: row.name, subtitle: row.code }) },
        {
            label: 'Categoria', className: 'col-nowrap',
            render: (row) => el('span', `category-tag category-tag--${row.category.toLowerCase()}`, CATEGORY_LABELS[row.category] ?? row.category),
        },
        { label: 'Entra no total', className: 'col-nowrap', render: (row) => (row.countsInTotal ? 'Sim' : 'Não, só informativo') },
        { label: 'Status', render: statusBadge },
    ],

    formDescription: (mode) => (mode === 'create'
        ? 'Escolha a categoria com cuidado: depois que o tipo for usado numa fatura, ela não muda mais.'
        : 'A categoria só muda enquanto o tipo não foi usado em nenhuma fatura.'),
    formFields: () => [
        { name: 'name', label: 'Nome', required: true, maxLength: 100, placeholder: 'Ex.: Energia injetada compensada', autocomplete: 'off', full: true },
        { name: 'code', label: 'Código', required: true, maxLength: 30, placeholder: 'Ex.: COMP_INJ', autocomplete: 'off' },
        {
            name: 'category', label: 'Categoria', type: 'select', required: true,
            options: CATEGORY_ORDER.map((value) => ({ value, label: CATEGORY_LABELS[value] })),
            help: CATEGORY_ORDER.map((value) => `${CATEGORY_LABELS[value]}: ${CATEGORY_HELP[value]}`).join(' '),
            full: true,
        },
        {
            name: 'countsInTotal', label: 'Entra no total da fatura', type: 'select', required: true, options: YES_NO,
            help: 'Não para linhas só informativas (ex.: saldo de créditos).',
        },
    ],
    valuesFrom: (row) => ({ name: row.name, code: row.code, category: row.category, countsInTotal: String(row.countsInTotal) }),
    toPayload: (data) => ({ ...data, code: data.code.toUpperCase(), countsInTotal: data.countsInTotal === 'true' }),

    deactivateEffect: 'Ele deixa de aparecer nos itens da fatura. Faturas já lançadas não mudam. Você pode reativar quando quiser.',
    reactivateEffect: 'Ele volta a aparecer nos itens da fatura.',
    editBlockedReason: () => null,
    toggleBlockedReason: () => null,
};

initSettingsPage([consumerUnitsSection, plantsSection, sourcesSection, itemTypesSection], {
    pageTitle: 'Configurações de Energia',
    extras: { units: 'api/units', bills: 'api/energy-bills', records: 'api/energy-generation-records' },
});
