/* ==========================================================================
   register.js — controlador da tela Fornecedores › Cadastrar Fornecedor.

   Fornecedor, ficha de qualificação e documentos vão juntos no
   POST /api/suppliers/registration (multipart): a parte "data" leva o JSON
   { supplier, qualification, documents } e a parte "files" se repete, um
   arquivo por documento e na mesma ordem. O backend grava tudo ou nada.

   Categorias, bancos e resultados vêm da API em paralelo. Os documentos são
   cartões clonados do <template data-doc-template>: cada um tem uma chave fixa
   (ids e grupo de rádio) e um índice que muda ao remover outro cartão, usado no
   data-field (documents[i].campo) para casar com os erros do backend.
   ========================================================================== */

import '../shell.js';
import { api } from '../api.js';
import { confirmModal } from '../modal.js';
import { toast, setFieldError, clearFieldErrors, clearErrorOnInput, applyMask, normalize } from '../ui.js';
import { todayIso, formatDay, dateTimeFormat } from '../format.js';

const ENDPOINT = 'api/suppliers/registration';
const SUBMIT_LABEL = 'Cadastrar fornecedor';
const EMPTY = '—';

// Espelham o backend: resultado 1 é "Aprovado"; 1 a 10 documentos; 8 MB por arquivo e 50 MB por envio
const APPROVED_RESULT_ID = 1;
const MAX_DOCUMENTS = 10;
const MB = 1024 * 1024;
const MAX_FILE_BYTES = 8 * MB;
const MAX_TOTAL_BYTES = 50 * MB;

const UFS = ['AC', 'AL', 'AP', 'AM', 'BA', 'CE', 'DF', 'ES', 'GO', 'MA', 'MT', 'MS', 'MG', 'PA', 'PB', 'PR', 'PE', 'PI', 'RJ', 'RN', 'RS', 'RO', 'RR', 'SC', 'SP', 'SE', 'TO'];

// Extensões aceitas (o backend confere o conteúdo de verdade) e o selo de cada uma
const FILE_KINDS = {
    pdf: { label: 'PDF', tone: 'pdf' },
    jpg: { label: 'JPG', tone: 'img' },
    jpeg: { label: 'JPG', tone: 'img' },
    png: { label: 'PNG', tone: 'img' },
    doc: { label: 'DOC', tone: 'doc' },
    docx: { label: 'DOC', tone: 'doc' },
    xls: { label: 'XLS', tone: 'xls' },
    xlsx: { label: 'XLS', tone: 'xls' },
};

const RESULT_HINTS = {
    approved: 'Pode fornecer sem ressalvas.',
    restricted: 'Pode fornecer, com pontos a acompanhar.',
    rejected: 'Não está apto a fornecer.',
};

/* Máscaras ----------------------------------------------------------------- */

const onlyDigits = (text) => String(text ?? '').replace(/\D/g, '');
const cnpjChars = (text) => String(text ?? '').toUpperCase().replace(/[^0-9A-Z]/g, '').slice(0, 14);

// "12ABC34501DE35" -> "12.ABC.345/01DE-35" (CNPJ alfanumérico: letras nas 12 primeiras posições)
function formatCnpj(text) {
    const c = cnpjChars(text);
    let out = c.slice(0, 2);
    if (c.length > 2) out += `.${c.slice(2, 5)}`;
    if (c.length > 5) out += `.${c.slice(5, 8)}`;
    if (c.length > 8) out += `/${c.slice(8, 12)}`;
    if (c.length > 12) out += `-${c.slice(12, 14)}`;
    return out;
}

// Dígito verificador do CNPJ alfanumérico: cada caractere vale (código ASCII - 48), pesos 2..9 da direita para a esquerda
function cnpjCheckDigit(body) {
    let sum = 0;
    let weight = 2;
    for (let i = body.length - 1; i >= 0; i--) {
        sum += (body.charCodeAt(i) - 48) * weight;
        weight = weight === 9 ? 2 : weight + 1;
    }
    const rest = sum % 11;
    return rest < 2 ? 0 : 11 - rest;
}

function isValidCnpj(cnpj) {
    if (!/^[0-9A-Z]{12}\d{2}$/.test(cnpj) || /^(.)\1{13}$/.test(cnpj)) return false;
    const first = cnpjCheckDigit(cnpj.slice(0, 12));
    const second = cnpjCheckDigit(cnpj.slice(0, 12) + first);
    return cnpj.slice(12) === `${first}${second}`;
}

function formatPhone(text) {
    const d = onlyDigits(text).slice(0, 11);
    if (!d) return '';
    if (d.length <= 2) return `(${d}`;
    const rest = d.slice(2);
    const split = d.length === 11 ? 5 : 4;
    if (rest.length <= split) return `(${d.slice(0, 2)}) ${rest}`;
    return `(${d.slice(0, 2)}) ${rest.slice(0, split)}-${rest.slice(split)}`;
}

function formatZip(text) {
    const d = onlyDigits(text).slice(0, 8);
    return d.length > 5 ? `${d.slice(0, 5)}-${d.slice(5)}` : d;
}

// applyMask do ui.js só conta dígitos; o CNPJ também tem letras, então o cursor segue letras e dígitos
function applyCnpjMask(input) {
    const caret = input.selectionStart ?? input.value.length;
    const significantBefore = input.value.slice(0, caret).replace(/[^0-9a-z]/gi, '').length;
    input.value = formatCnpj(input.value);
    let position = 0;
    for (let seen = 0; position < input.value.length && seen < significantBefore; position++) {
        if (/[0-9A-Z]/.test(input.value[position])) seen++;
    }
    input.setSelectionRange(position, position);
}

const MASKS = {
    cnpj: { apply: applyCnpjMask, parse: (text) => cnpjChars(text) || null },
    phone: { apply: (input) => applyMask(input, formatPhone), parse: (text) => onlyDigits(text) || null },
    zip: { apply: (input) => applyMask(input, formatZip), parse: (text) => onlyDigits(text) || null },
};

const sizeFormat = new Intl.NumberFormat('pt-BR', { maximumFractionDigits: 1 });

function formatSize(bytes) {
    if (bytes < MB) return `${Math.max(1, Math.round(bytes / 1024))} KB`;
    return `${sizeFormat.format(bytes / MB)} MB`;
}

function plural(count, one, many) {
    return `${count} ${count === 1 ? one : many}`;
}

/* Campos do fornecedor e da ficha ------------------------------------------ */

// Espelha SupplierRequest e QualificationDetailsRequest, na ordem em que aparecem na tela
// (o primeiro erro recebe o foco). `lookup` = opções da API, enviadas como número
const FIELDS = [
    {
        name: 'supplier.cnpj', required: true, mask: 'cnpj',
        validate: (value) => {
            if (value.length !== 14) return 'Informe os 14 caracteres do CNPJ.';
            if (!/^[0-9A-Z]{12}\d{2}$/.test(value)) return 'Os dois últimos caracteres do CNPJ são números.';
            return isValidCnpj(value) ? null : 'CNPJ inválido. Confira os dígitos verificadores.';
        },
    },
    { name: 'supplier.stateRegistration', required: true, maxLength: 20 },
    { name: 'supplier.corporateName', required: true, maxLength: 255 },
    { name: 'supplier.tradeName', maxLength: 255 },
    { name: 'supplier.supplyCategoryId', required: true, type: 'select', lookup: 'categories' },
    { name: 'supplier.productDescription' },
    { name: 'supplier.zipCode', mask: 'zip', validate: (value) => (value.length === 8 ? null : 'Informe os 8 dígitos do CEP.') },
    { name: 'supplier.street', maxLength: 255 },
    { name: 'supplier.number', maxLength: 255 },
    { name: 'supplier.complement', maxLength: 100 },
    { name: 'supplier.neighborhood', maxLength: 100 },
    { name: 'supplier.city', maxLength: 100 },
    { name: 'supplier.state', type: 'select' },
    { name: 'supplier.contactName', required: true, maxLength: 150 },
    {
        name: 'supplier.email', required: true, maxLength: 255,
        validate: (value) => (/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value) ? null : 'Informe um e-mail válido.'),
    },
    {
        name: 'supplier.phone', required: true, mask: 'phone',
        validate: (value) => (value.length >= 10 ? null : 'Informe DDD + número (10 ou 11 dígitos).'),
    },
    { name: 'supplier.website', maxLength: 255 },
    { name: 'supplier.bankId', required: true, type: 'select', lookup: 'banks' },
    { name: 'supplier.agency', required: true, maxLength: 10 },
    { name: 'supplier.account', required: true, maxLength: 20 },
    { name: 'qualification.filledByName', required: true, maxLength: 150 },
    { name: 'qualification.filledByPosition', required: true, maxLength: 100 },
    {
        name: 'qualification.filledAt', required: true, type: 'date',
        validate: (value) => (value > todayIso() ? 'A data do preenchimento não pode ser futura.' : null),
    },
    { name: 'qualification.qualificationDate', required: true, type: 'date' },
    { name: 'qualification.resultId', required: true, type: 'radio', lookup: 'results' },
    {
        name: 'qualification.resultNotes', requiredWhen: needsResultNotes,
        requiredMessage: 'Explique o resultado quando ele não for Aprovado.',
    },
    { name: 'qualification.boardApprovalNotes' },
];

const LOOKUPS = {
    categories: { endpoint: 'api/supply-categories', placeholder: 'Selecione o produto ou serviço', label: (row) => row.name },
    banks: { endpoint: 'api/banks', placeholder: 'Selecione o banco', label: (row) => `${row.name} (${row.code})` },
    results: { endpoint: 'api/qualification-results' },
};

/* Elementos e estado ------------------------------------------------------- */

const form = document.querySelector('[data-supplier-form]');
const layout = document.querySelector('[data-layout]');
const formAlert = form.querySelector('[data-form-alert]');
const submitButton = form.querySelector('[data-submit]');
const clearButton = form.querySelector('[data-clear]');
const lookupsError = form.querySelector('[data-lookups-error]');
const categoryEmpty = form.querySelector('[data-category-empty]');
const resultsEl = form.querySelector('[data-results]');
const resultNotesField = form.querySelector('[data-result-notes]');
const ieInput = form.elements['supplier.stateRegistration'];
const ieExempt = form.querySelector('[data-ie-exempt]');
const filledAtInput = form.elements['qualification.filledAt'];
const sections = form.querySelectorAll('.nip-section');

const docsSection = form.querySelector('[data-docs-section]');
const docList = form.querySelector('[data-doc-list]');
const docTemplate = document.querySelector('[data-doc-template]');
const addDocButton = form.querySelector('[data-doc-add]');

const successEl = document.querySelector('[data-success]');

const state = {
    lookups: 'loading',
    rows: { categories: [], banks: [], results: [] },
    busy: false,
};

// Cartões de documento na ordem da tela: { key, el, file, autoName }
const docs = [];
let docSequence = 0;
let ieBeforeExempt = '';

/* Início ------------------------------------------------------------------- */

form.elements['supplier.state'].append(...UFS.map((uf) => new Option(uf, uf)));
filledAtInput.max = todayIso();

clearErrorOnInput(form);
FIELDS.filter((field) => field.mask).forEach((field) => {
    const input = form.elements[field.name];
    input.addEventListener('input', () => MASKS[field.mask].apply(input));
    input.addEventListener('blur', () => validateOnBlur(field));
});
form.elements['supplier.email'].addEventListener('blur', () => validateOnBlur(fieldByName('supplier.email')));
ieExempt.addEventListener('change', syncIeExempt);
form.addEventListener('change', (event) => {
    if (event.target.name === 'qualification.resultId') syncResultNotes({ focus: true });
});
form.addEventListener('input', render);
form.addEventListener('change', render);
form.addEventListener('submit', submit);
clearButton.addEventListener('click', confirmClear);
addDocButton.addEventListener('click', () => addDocument());
form.querySelector('[data-lookups-retry]').addEventListener('click', loadLookups);
successEl.querySelector('[data-register-another]').addEventListener('click', startOver);
setupDragAndDrop();

// Evita perder o que já foi digitado ao sair da página
window.addEventListener('beforeunload', (event) => {
    if (isDirty() && !state.busy && layout.hidden === false) event.preventDefault();
});

addDocument({ focus: false });
render();
loadLookups();

/* Opções da API ------------------------------------------------------------ */

function byName(a, b) {
    return String(a.name).localeCompare(String(b.name), 'pt-BR');
}

// Só opções ativas entram num cadastro novo (o backend recusa as inativas)
function activeRows(rows) {
    return (Array.isArray(rows) ? rows : []).filter((row) => row.isActive !== false);
}

async function loadLookups() {
    state.lookups = 'loading';
    renderLookups();
    try {
        const entries = await Promise.all(Object.entries(LOOKUPS).map(async ([key, { endpoint }]) => [key, await api.get(endpoint)]));
        entries.forEach(([key, rows]) => {
            // Resultados na ordem do cadastro (Aprovado, com restrição, Reprovado); o resto em ordem alfabética
            state.rows[key] = key === 'results'
                ? activeRows(rows).sort((a, b) => a.id - b.id)
                : activeRows(rows).sort(byName);
        });
        state.lookups = 'ready';
    } catch (error) {
        state.lookups = 'error';
        lookupsError.querySelector('[data-lookups-error-text]').textContent = error.message;
    }
    renderLookups();
    render();
}

function hasCategories() {
    return state.rows.categories.length > 0;
}

function canSubmit() {
    return state.lookups === 'ready' && hasCategories() && !state.busy;
}

function renderLookups() {
    const { lookups } = state;
    lookupsError.hidden = lookups !== 'error';
    submitButton.disabled = !canSubmit();
    if (lookups !== 'ready') {
        FIELDS.filter((field) => field.type === 'select' && field.lookup).forEach((field) => {
            const select = form.elements[field.name];
            select.disabled = true;
            if (lookups === 'error') select.replaceChildren(new Option('Opções indisponíveis', ''));
        });
        return;
    }

    FIELDS.filter((field) => field.type === 'select' && field.lookup).forEach(renderSelect);
    renderResults();

    // Sem categoria ativa não há como cadastrar: o aviso explica e o envio fica bloqueado
    const categorySelect = form.elements['supplier.supplyCategoryId'];
    categoryEmpty.hidden = hasCategories();
    if (!hasCategories()) {
        categorySelect.replaceChildren(new Option('Nenhuma categoria ativa', ''));
        categorySelect.disabled = true;
    }
}

function renderSelect(field) {
    const select = form.elements[field.name];
    const selected = select.value;
    const { placeholder, label } = LOOKUPS[field.lookup];
    const options = state.rows[field.lookup].map((row) => {
        const option = new Option(label(row), String(row.id));
        option.title = option.text;
        return option;
    });
    select.replaceChildren(new Option(placeholder, ''), ...options);
    select.value = select.querySelector(`option[value="${CSS.escape(selected)}"]`) ? selected : '';
    select.disabled = false;
}

function resultTone(row) {
    if (!row) return 'neutral';
    if (row.id === APPROVED_RESULT_ID) return 'approved';
    return normalize(row.name).includes('reprov') ? 'rejected' : 'restricted';
}

function renderResults() {
    const selected = form.querySelector('input[name="qualification.resultId"]:checked')?.value ?? '';
    resultsEl.replaceChildren(...state.rows.results.map((result) => {
        const tone = resultTone(result);
        const option = document.createElement('label');
        option.className = `nature-option result-option result-option--${tone}`;

        const input = document.createElement('input');
        input.type = 'radio';
        input.name = 'qualification.resultId';
        input.value = String(result.id);
        input.checked = input.value === selected;
        input.setAttribute('aria-describedby', 'qualification-result-error');

        const radio = document.createElement('span');
        radio.className = 'nature-option__radio';
        radio.setAttribute('aria-hidden', 'true');

        const text = document.createElement('span');
        text.className = 'nature-option__text';
        const title = document.createElement('span');
        title.className = 'nature-option__title';
        title.textContent = result.name;
        const description = document.createElement('span');
        description.className = 'nature-option__description';
        description.textContent = RESULT_HINTS[tone] ?? '';
        text.append(title, description);

        option.append(input, radio, text);
        return option;
    }));
    syncResultNotes();
}

function findById(rows, id) {
    return id ? rows.find((row) => String(row.id) === String(id)) : undefined;
}

/* Comportamentos dos campos ------------------------------------------------ */

function selectedResultId() {
    const value = form.querySelector('input[name="qualification.resultId"]:checked')?.value;
    return value ? Number(value) : null;
}

function needsResultNotes() {
    const id = selectedResultId();
    return id !== null && id !== APPROVED_RESULT_ID;
}

// A observação do resultado só aparece (e só é obrigatória) fora do "Aprovado"
function syncResultNotes({ focus = false } = {}) {
    const show = needsResultNotes();
    const wasHidden = resultNotesField.hidden;
    resultNotesField.hidden = !show;
    if (!show) setFieldError(form, 'qualification.resultNotes', null);
    if (show && wasHidden && focus) form.elements['qualification.resultNotes'].focus();
}

// "Isento" preenche ISENTO e trava o campo; desmarcar devolve o que havia antes
function syncIeExempt() {
    if (ieExempt.checked) {
        if (ieInput.value.trim().toUpperCase() !== 'ISENTO') ieBeforeExempt = ieInput.value;
        ieInput.value = 'ISENTO';
        ieInput.readOnly = true;
    } else {
        if (ieInput.readOnly) ieInput.value = ieBeforeExempt;
        ieInput.readOnly = false;
    }
    ieInput.classList.toggle('is-locked', ieInput.readOnly);
    render();
}

/* Leitura e validação ------------------------------------------------------ */

function fieldByName(name) {
    return FIELDS.find((field) => field.name === name);
}

function readValue(field) {
    const control = field.type === 'radio'
        ? form.querySelector(`input[name="${field.name}"]:checked`)
        : form.elements[field.name];
    if (!control) return null;
    if (field.mask) return MASKS[field.mask].parse(control.value);
    const value = control.value.trim();
    if (value === '') return null;
    if (field.lookup) return Number(value);
    return value;
}

function isRequired(field) {
    return Boolean(field.required || field.requiredWhen?.());
}

function validateField(field, value) {
    if (value === null || value === undefined) {
        if (!isRequired(field)) return null;
        if (field.requiredMessage) return field.requiredMessage;
        return field.type === 'radio' || field.type === 'select' ? 'Selecione uma opção.' : 'Preencha este campo.';
    }
    if (field.maxLength && String(value).length > field.maxLength) return `Use no máximo ${field.maxLength} caracteres.`;
    return field.validate?.(value) ?? null;
}

function validateOnBlur(field) {
    const value = readValue(field);
    if (value === null) return;
    setFieldError(form, field.name, validateField(field, value));
}

function readSection(prefix) {
    const section = {};
    FIELDS.filter((field) => field.name.startsWith(`${prefix}.`)).forEach((field) => {
        section[field.name.slice(prefix.length + 1)] = readValue(field);
    });
    return section;
}

function buildPayload() {
    const qualification = readSection('qualification');
    // Observação escondida (resultado Aprovado) não vai junto
    if (!needsResultNotes()) qualification.resultNotes = null;
    return {
        supplier: readSection('supplier'),
        qualification,
        documents: docs.map(readDocument),
    };
}

function isDirty() {
    return FIELDS.some((field) => readValue(field) !== null)
        || docs.some((doc) => doc.file || Object.values(readDocument(doc)).some((value) => typeof value === 'string'));
}

/* Documentos --------------------------------------------------------------- */

function docInput(doc, role) {
    return doc.el.querySelector(`[data-doc-input="${role}"]`);
}

function addDocument({ focus = true } = {}) {
    if (docs.length >= MAX_DOCUMENTS) return null;

    const key = ++docSequence;
    const el = docTemplate.content.firstElementChild.cloneNode(true);
    const doc = { key, el, file: null, autoName: null };

    // Ids e grupo de rádio pela chave fixa: não mudam quando outro cartão sai
    el.querySelectorAll('[data-doc-field]').forEach((field) => {
        const role = field.dataset.docField;
        const errorId = `doc-${key}-${role}-error`;
        field.querySelector('[data-field-error]').id = errorId;
        field.querySelectorAll('[data-doc-input]').forEach((input) => {
            if (input.type === 'radio') input.name = `doc-${key}-${role}`;
            else input.id = `doc-${key}-${role}`;
            input.setAttribute('aria-describedby', errorId);
        });
        const label = field.querySelector(`[data-doc-label="${role}"]`);
        if (label) label.htmlFor = `doc-${key}-${role}`;
    });
    const hasExpiry = docInput(doc, 'hasExpiry');
    hasExpiry.id = `doc-${key}-hasExpiry`;
    el.querySelector('[data-doc-expired]').id = `doc-${key}-expired`;
    docInput(doc, 'expiryDate').setAttribute('aria-describedby', `doc-${key}-expired doc-${key}-expiryDate-error`);

    const fileInput = docInput(doc, 'file');
    const pickFile = () => { if (!state.busy) fileInput.click(); };
    el.querySelector('[data-doc-drop]').addEventListener('click', pickFile);
    el.querySelector('[data-doc-replace]').addEventListener('click', pickFile);
    fileInput.addEventListener('change', () => {
        if (fileInput.files.length) distributeFiles([...fileInput.files], doc);
        fileInput.value = ''; // permite escolher o mesmo arquivo de novo
    });
    el.querySelector('[data-doc-clear]').addEventListener('click', () => {
        setDocFile(doc, null);
        el.querySelector('[data-doc-drop]').focus();
    });
    el.querySelector('[data-doc-remove]').addEventListener('click', () => removeDocument(doc));
    hasExpiry.addEventListener('change', () => {
        const field = el.querySelector('[data-doc-field="expiryDate"]');
        field.hidden = !hasExpiry.checked;
        if (hasExpiry.checked) docInput(doc, 'expiryDate').focus();
        else setFieldError(form, field.dataset.field, null);
    });
    const noteToggle = el.querySelector('[data-doc-note-toggle]');
    noteToggle.addEventListener('click', () => {
        el.querySelector('[data-doc-field="notes"]').hidden = false;
        noteToggle.hidden = true;
        docInput(doc, 'notes').focus();
    });

    docs.push(doc);
    docList.append(el);
    renderDocuments();
    render();

    if (focus) {
        el.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
        el.querySelector('[data-doc-drop]').focus({ preventScroll: true });
    }
    return doc;
}

function removeDocument(doc) {
    if (docs.length <= 1 || state.busy) return;
    const index = docs.indexOf(doc);
    docs.splice(index, 1);
    doc.el.remove();
    renderDocuments();
    render();
    // Foco no cartão que ocupou o lugar (ou no anterior, se era o último)
    const next = docs[Math.min(index, docs.length - 1)];
    next.el.querySelector('[data-doc-remove]').focus();
    toast(`Documento ${index + 1} removido.`);
}

function fileKind(file) {
    const extension = file.name.includes('.') ? file.name.split('.').pop().toLowerCase() : '';
    return FILE_KINDS[extension] ?? null;
}

function fileError(file) {
    if (!fileKind(file)) return 'Tipo de arquivo não aceito. Use PDF, JPG, PNG, Word ou Excel.';
    if (file.size === 0) return 'O arquivo está vazio.';
    if (file.size > MAX_FILE_BYTES) return `O arquivo tem ${formatSize(file.size)}; o limite é 8 MB.`;
    return null;
}

function setDocFile(doc, file) {
    doc.file = file;
    const { el } = doc;
    el.querySelector('[data-doc-drop]').hidden = Boolean(file);
    el.querySelector('[data-doc-chip]').hidden = !file;

    if (file) {
        const kind = fileKind(file);
        const type = el.querySelector('[data-doc-type]');
        type.textContent = kind.label;
        type.className = `doc-type doc-type--${kind.tone}`;
        const name = el.querySelector('[data-doc-filename]');
        name.textContent = file.name;
        name.title = file.name;
        el.querySelector('[data-doc-filesize]').textContent = formatSize(file.size);

        // Nome do documento sugerido pelo arquivo, sem sobrescrever o que a pessoa digitou
        const nameInput = docInput(doc, 'name');
        if (nameInput.value.trim() === '' || nameInput.value === doc.autoName) {
            const suggestion = file.name.replace(/\.[^.]+$/, '').replace(/[_]+/g, ' ').trim().slice(0, 255);
            nameInput.value = suggestion;
            doc.autoName = suggestion;
            setFieldError(form, el.querySelector('[data-doc-field="name"]').dataset.field, null);
        }
    }
    setFieldError(form, el.querySelector('[data-doc-field="file"]').dataset.field, null);
    setFieldError(form, 'documents', null);
    renderDocuments();
    render();
}

/**
 * Coloca arquivos nos cartões: primeiro no cartão alvo (se houver), depois nos
 * cartões ainda sem arquivo e, por fim, em cartões novos até o limite de 10.
 * Um arquivo só escolhido para um cartão mostra o erro no próprio cartão.
 */
function distributeFiles(files, target = null) {
    if (files.length === 1 && target) {
        const error = fileError(files[0]);
        if (error) {
            setFieldError(form, target.el.querySelector('[data-doc-field="file"]').dataset.field, error);
            return;
        }
        setDocFile(target, files[0]);
        return;
    }

    const slots = [target, ...docs.filter((doc) => !doc.file && doc !== target)].filter(Boolean);
    const rejected = [];
    files.forEach((file) => {
        const error = fileError(file);
        if (error) {
            rejected.push(`${file.name}: ${error}`);
            return;
        }
        const doc = slots.shift() ?? addDocument({ focus: false });
        if (!doc) {
            rejected.push(`${file.name}: o limite é de ${MAX_DOCUMENTS} documentos por cadastro.`);
            return;
        }
        setDocFile(doc, file);
    });
    if (rejected.length) toast(`Não entraram: ${rejected.join(' ')}`, { type: 'danger', duration: 8000 });
}

function readDocument(doc) {
    const text = (role) => docInput(doc, role).value.trim() || null;
    const hasExpiry = docInput(doc, 'hasExpiry').checked;
    return {
        name: text('name'),
        description: text('description'),
        hasExpiry,
        expiryDate: hasExpiry ? text('expiryDate') : null,
        isConformity: doc.el.querySelector('[data-doc-input="isConformity"]:checked')?.value !== 'false',
        notes: text('notes'),
    };
}

function validateDocument(doc) {
    const data = readDocument(doc);
    const errors = [];
    if (!doc.file) errors.push(['file', 'Anexe o arquivo deste documento.']);
    if (!data.name) errors.push(['name', 'Preencha este campo.']);
    else if (data.name.length > 255) errors.push(['name', 'Use no máximo 255 caracteres.']);
    if (!data.description) errors.push(['description', 'Preencha este campo.']);
    else if (data.description.length > 255) errors.push(['description', 'Use no máximo 255 caracteres.']);
    if (data.hasExpiry && !data.expiryDate) errors.push(['expiryDate', 'Informe a data de validade.']);
    return errors;
}

function isDocComplete(doc) {
    return validateDocument(doc).length === 0;
}

function totalBytes() {
    return docs.reduce((sum, doc) => sum + (doc.file?.size ?? 0), 0);
}

// Numeração, data-field (documents[i].campo), botão remover, contador e medidor de tamanho
function renderDocuments() {
    const single = docs.length === 1;
    docs.forEach((doc, index) => {
        const { el } = doc;
        el.querySelector('[data-doc-title]').textContent = `Documento ${index + 1}`;
        el.setAttribute('aria-label', `Documento ${index + 1}`);
        el.querySelectorAll('[data-doc-field]').forEach((field) => {
            field.dataset.field = `documents[${index}].${field.dataset.docField}`;
        });

        const remove = el.querySelector('[data-doc-remove]');
        remove.setAttribute('aria-label', single ? 'O cadastro precisa de ao menos um documento' : `Remover documento ${index + 1}`);
        remove.dataset.tooltip = single ? 'Ao menos 1 documento' : 'Remover documento';
        remove.setAttribute('aria-disabled', String(single));

        const expiry = docInput(doc, 'expiryDate').value;
        el.querySelector('[data-doc-expired]').hidden = !(docInput(doc, 'hasExpiry').checked && expiry && expiry < todayIso());
        el.classList.toggle('is-complete', isDocComplete(doc));
    });

    const count = docs.length;
    form.querySelector('[data-doc-count]').textContent = `${count} de ${MAX_DOCUMENTS} documentos`;
    addDocButton.disabled = count >= MAX_DOCUMENTS || state.busy;
    addDocButton.title = count >= MAX_DOCUMENTS ? `Limite de ${MAX_DOCUMENTS} documentos atingido` : '';

    const total = totalBytes();
    const over = total > MAX_TOTAL_BYTES;
    form.querySelector('[data-doc-size-text]').textContent = `${total ? formatSize(total) : '0 MB'} de 50 MB`;
    const fill = form.querySelector('[data-doc-size-fill]');
    fill.style.width = `${Math.min(100, (total / MAX_TOTAL_BYTES) * 100)}%`;
    fill.parentElement.parentElement.classList.toggle('is-over', over);
}

/* Arrastar e soltar -------------------------------------------------------- */

function hasFiles(event) {
    return Array.from(event.dataTransfer?.types ?? []).includes('Files');
}

function docFromElement(element) {
    const card = element?.closest?.('[data-doc]');
    return card ? docs.find((doc) => doc.el === card) ?? null : null;
}

function setupDragAndDrop() {
    let depth = 0;
    const markTarget = (doc) => docs.forEach((item) => item.el.classList.toggle('is-drop-target', item === doc));
    const stop = () => {
        depth = 0;
        docsSection.classList.remove('is-dragging');
        markTarget(null);
    };

    docsSection.addEventListener('dragenter', (event) => {
        if (!hasFiles(event) || state.busy) return;
        depth++;
        docsSection.classList.add('is-dragging');
    });
    docsSection.addEventListener('dragleave', (event) => {
        if (!hasFiles(event)) return;
        depth = Math.max(0, depth - 1);
        if (depth === 0) stop();
    });
    docsSection.addEventListener('dragover', (event) => {
        if (!hasFiles(event)) return;
        event.preventDefault();
        event.dataTransfer.dropEffect = state.busy ? 'none' : 'copy';
        markTarget(docFromElement(event.target));
    });
    docsSection.addEventListener('drop', (event) => {
        if (!hasFiles(event)) return;
        event.preventDefault();
        const target = docFromElement(event.target);
        stop();
        if (!state.busy) distributeFiles([...event.dataTransfer.files], target);
    });

    // Arquivo solto fora da área de documentos não deve abrir no navegador (e perder o formulário)
    window.addEventListener('dragover', (event) => { if (hasFiles(event)) event.preventDefault(); });
    window.addEventListener('drop', (event) => {
        if (hasFiles(event) && !docsSection.contains(event.target)) event.preventDefault();
    });
}

/* Resumo ao vivo ----------------------------------------------------------- */

function render() {
    renderDocuments();
    renderSummary();
}

function setSummary(name, value) {
    const target = document.querySelector(`[data-summary="${name}"]`);
    target.textContent = value || EMPTY;
    target.classList.toggle('is-empty', !value);
    if (value) target.title = value;
    else target.removeAttribute('title');
}

function renderSummary() {
    const supplier = readSection('supplier');
    const qualification = readSection('qualification');

    setSummary('cnpj', supplier.cnpj && formatCnpj(supplier.cnpj));
    setSummary('corporateName', supplier.corporateName);
    setSummary('supplyCategoryId', findById(state.rows.categories, supplier.supplyCategoryId)?.name);
    setSummary('contactName', supplier.contactName);
    setSummary('phone', supplier.phone && formatPhone(supplier.phone));
    const bank = findById(state.rows.banks, supplier.bankId);
    setSummary('bankId', bank && LOOKUPS.banks.label(bank));
    setSummary('qualificationDate', qualification.qualificationDate && formatDay(qualification.qualificationDate));

    const result = findById(state.rows.results, qualification.resultId);
    const resultBadge = document.querySelector('[data-summary-result]');
    resultBadge.textContent = result?.name ?? '';
    resultBadge.className = `badge result-badge result-badge--${resultTone(result)}`;
    resultBadge.hidden = !result;

    renderSummaryDocs();

    // Progresso: obrigatórios preenchidos (CNPJ e telefone só contam completos) + documentos completos
    const required = FIELDS.filter(isRequired);
    const filled = required.filter((field) => {
        const value = readValue(field);
        if (value === null) return false;
        return field.mask ? !validateField(field, value) : true;
    }).length + docs.filter(isDocComplete).length;
    const total = required.length + docs.length;

    const text = `${filled} de ${total} obrigatórios`;
    document.querySelector('[data-progress-text]').textContent = text;
    document.querySelector('[data-progress-compact]').textContent = text;
    document.querySelector('[data-progress-fill]').style.width = `${(filled / total) * 100}%`;
    const bar = document.querySelector('[data-progress-bar]');
    bar.setAttribute('aria-valuemax', String(total));
    bar.setAttribute('aria-valuenow', String(filled));
}

function renderSummaryDocs() {
    document.querySelector('[data-summary-docs-size]').textContent = totalBytes() ? formatSize(totalBytes()) : '';
    document.querySelector('[data-summary-docs]').replaceChildren(...docs.map((doc, index) => {
        const data = readDocument(doc);
        const item = document.createElement('li');
        item.className = `summary-doc${doc.file ? '' : ' is-missing'}`;

        const type = document.createElement('span');
        const kind = doc.file ? fileKind(doc.file) : null;
        type.className = `doc-type doc-type--sm${kind ? ` doc-type--${kind.tone}` : ' doc-type--empty'}`;
        type.textContent = kind?.label ?? '';
        type.setAttribute('aria-hidden', 'true');

        const text = document.createElement('span');
        text.className = 'summary-doc__text';
        const name = document.createElement('span');
        name.className = 'summary-doc__name';
        name.textContent = data.name ?? `Documento ${index + 1}`;
        const meta = document.createElement('span');
        meta.className = 'summary-doc__meta';
        if (!doc.file) meta.textContent = 'Sem arquivo';
        else if (!data.hasExpiry) meta.textContent = 'Sem validade';
        else meta.textContent = data.expiryDate ? `Válido até ${formatDay(data.expiryDate)}` : 'Validade não informada';
        if (!data.isConformity) meta.textContent += ', não conforme';
        text.append(name, meta);

        item.append(type, text);
        return item;
    }));
}

/* Envio -------------------------------------------------------------------- */

async function submit(event) {
    event.preventDefault();
    if (!canSubmit()) return;

    showAlert(null);
    clearFieldErrors(form);

    const errors = [];
    FIELDS.forEach((field) => {
        const message = validateField(field, readValue(field));
        if (message) errors.push([field.name, message]);
    });
    docs.forEach((doc, index) => {
        validateDocument(doc).forEach(([role, message]) => errors.push([`documents[${index}].${role}`, message]));
    });
    if (totalBytes() > MAX_TOTAL_BYTES) {
        errors.push(['documents', `Os arquivos somam ${formatSize(totalBytes())}; o limite por cadastro é 50 MB.`]);
    }
    if (errors.length) {
        errors.forEach(([name, message]) => setFieldError(form, name, message));
        focusField(errors[0][0]);
        return;
    }

    const formData = new FormData();
    formData.append('data', new Blob([JSON.stringify(buildPayload())], { type: 'application/json' }));
    docs.forEach((doc) => formData.append('files', doc.file, doc.file.name));

    setBusy(true);
    try {
        const created = await api.upload(ENDPOINT, formData, { onProgress: renderUploadProgress });
        setBusy(false);
        showSuccess(created);
        toast(`Fornecedor ${created.supplier.corporateName} cadastrado.`);
    } catch (error) {
        setBusy(false);
        handleSubmitError(error);
    }
}

// Erros de regra de negócio chegam sem `fields`: o texto diz a qual campo pertencem
const MESSAGE_FIELDS = [
    [/CNPJ/i, 'supplier.cnpj'],
    [/categoria/i, 'supplier.supplyCategoryId'],
    [/banco/i, 'supplier.bankId'],
    [/observa[cç][aã]o do resultado/i, 'qualification.resultNotes'],
    [/resultado/i, 'qualification.resultId'],
];

function fieldForMessage(message) {
    // "Documento 2: Informe a data de validade do documento." -> cartão 2
    const match = /^Documento (\d+):\s*(.+)$/.exec(message ?? '');
    if (match) {
        const index = Number(match[1]) - 1;
        if (!docs[index]) return null;
        return [`documents[${index}].${/validade/i.test(match[2]) ? 'expiryDate' : 'file'}`, match[2]];
    }
    const rule = MESSAGE_FIELDS.find(([pattern]) => pattern.test(message ?? ''));
    return rule ? [rule[1], message] : null;
}

function handleSubmitError(error) {
    const fieldErrors = Object.entries(error.fields ?? {});
    if (!fieldErrors.length && error.status !== 413) {
        const mapped = fieldForMessage(error.message);
        if (mapped) fieldErrors.push(mapped);
    }

    const unmatched = fieldErrors.filter(([name, message]) => !setFieldError(form, name, message));
    if (unmatched.length) showAlert(unmatched.map(([, text]) => text).join(' '));
    else if (!fieldErrors.length) {
        showAlert(error.status === 413
            ? 'O envio passou do limite: até 8 MB por arquivo e 50 MB somados. Troque ou remova algum arquivo.'
            : error.message);
    }

    const invalid = fieldErrors.find(([name]) => form.querySelector(`[data-field="${name}"]`));
    if (invalid) focusField(invalid[0]);
    else formAlert.scrollIntoView({ block: 'center', behavior: 'smooth' });
}

function focusField(name) {
    const field = form.querySelector(`[data-field="${name}"]`);
    if (!field) return;
    // Um campo escondido (ex.: validade de documento) revela o pai antes do foco
    if (field.hidden) field.hidden = false;
    const controls = [...field.querySelectorAll('input, select, textarea, button')]
        .filter((control) => control.type !== 'file' && !control.hidden && control.offsetParent !== null);
    const control = controls.find((item) => item.type === 'radio' && item.checked) ?? controls[0];
    field.scrollIntoView({ block: 'center', behavior: 'smooth' });
    control?.focus({ preventScroll: true });
}

function renderUploadProgress(fraction) {
    // Com tudo enviado, falta o servidor conferir os arquivos e gravar
    const label = fraction < 1 ? `Enviando ${Math.round(fraction * 100)}%` : 'Salvando...';
    submitButton.querySelector('[data-submit-label]').textContent = label;
}

function setBusy(busy) {
    state.busy = busy;
    submitButton.disabled = !canSubmit();
    clearButton.disabled = busy;
    addDocButton.disabled = busy || docs.length >= MAX_DOCUMENTS;
    sections.forEach((section) => { section.inert = busy; });
    submitButton.querySelector('.btn__spinner').hidden = !busy;
    submitButton.querySelector('[data-submit-icon]').hidden = busy;
    submitButton.querySelector('[data-submit-label]').textContent = busy ? 'Enviando 0%' : SUBMIT_LABEL;
    form.setAttribute('aria-busy', String(busy));
}

function showAlert(message) {
    formAlert.lastElementChild.textContent = message ?? '';
    formAlert.hidden = !message;
}

/* Confirmação e limpeza ---------------------------------------------------- */

function showSuccess({ supplier, qualification, documents = [] }) {
    successEl.querySelector('[data-success-text]').textContent =
        `${supplier.corporateName} foi cadastrado com a ficha de qualificação e ${plural(documents.length, 'documento', 'documentos')}.`;

    const createdAt = supplier.createdAt ? dateTimeFormat.format(new Date(supplier.createdAt)) : null;
    const items = [
        ['Razão social', supplier.corporateName, true],
        ['CNPJ', formatCnpj(supplier.cnpj)],
        ['Inscrição estadual', supplier.stateRegistration],
        ['Fornecimento', supplier.supplyCategoryName],
        ['Banco', supplier.bankName],
        ['Resultado', qualification?.resultName],
        ['Data da qualificação', qualification?.qualificationDate && formatDay(qualification.qualificationDate)],
        ['Cadastrado', [createdAt, supplier.insertedByName && `por ${supplier.insertedByName}`].filter(Boolean).join(' '), true],
    ];
    successEl.querySelector('[data-success-list]').replaceChildren(...items.map(([label, value, full]) => {
        const item = document.createElement('div');
        if (full) item.className = 'is-full';
        const dt = document.createElement('dt');
        dt.textContent = label;
        const dd = document.createElement('dd');
        dd.textContent = value || EMPTY;
        item.append(dt, dd);
        return item;
    }));

    successEl.querySelector('[data-success-docs]').replaceChildren(...documents.map((document_) => {
        const item = document.createElement('li');
        item.className = 'summary-doc';
        const kind = document_.file ? fileKind({ name: document_.file.originalName }) : null;
        const type = document.createElement('span');
        type.className = `doc-type doc-type--sm${kind ? ` doc-type--${kind.tone}` : ' doc-type--empty'}`;
        type.textContent = kind?.label ?? '';
        type.setAttribute('aria-hidden', 'true');

        const text = document.createElement('span');
        text.className = 'summary-doc__text';
        const name = document.createElement('span');
        name.className = 'summary-doc__name';
        name.textContent = document_.name;
        const meta = document.createElement('span');
        meta.className = 'summary-doc__meta';
        meta.textContent = [
            document_.file && `${document_.file.originalName}, ${formatSize(document_.file.sizeBytes)}`,
            document_.hasExpiry ? `válido até ${formatDay(document_.expiryDate)}` : 'sem validade',
            document_.isConformity ? null : 'não conforme',
        ].filter(Boolean).join('; ');
        text.append(name, meta);
        item.append(type, text);
        return item;
    }));

    layout.hidden = true;
    successEl.hidden = false;
    window.scrollTo({ top: 0, behavior: 'smooth' });
    successEl.querySelector('#sucesso-title').focus({ preventScroll: true });
}

function resetForm() {
    form.reset();
    docs.splice(0).forEach((doc) => doc.el.remove());
    addDocument({ focus: false });
    clearFieldErrors(form);
    showAlert(null);
    ieBeforeExempt = '';
    ieInput.readOnly = false;
    ieInput.classList.remove('is-locked');
    syncResultNotes();
    filledAtInput.max = todayIso();
    render();
}

function startOver() {
    resetForm();
    successEl.hidden = true;
    layout.hidden = false;
    window.scrollTo({ top: 0, behavior: 'smooth' });
    form.elements['supplier.cnpj'].focus({ preventScroll: true });
}

async function confirmClear() {
    if (!isDirty()) {
        resetForm();
        return;
    }
    const confirmed = await confirmModal({
        title: 'Limpar formulário?',
        message: 'Tudo o que foi preenchido, incluindo os arquivos anexados, será apagado.',
        confirmLabel: 'Limpar',
        tone: 'danger',
        iconName: 'trash',
        onConfirm: async () => {},
    });
    if (confirmed) {
        resetForm();
        form.elements['supplier.cnpj'].focus();
    }
}
