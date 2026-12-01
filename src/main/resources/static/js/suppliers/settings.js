/* ==========================================================================
   settings.js — Fornecedores › Configurações (ADMINISTRATOR e EMPLOYEE_SUPPLIERS).

   CRUD dos cadastros usados no cadastro de fornecedores: categorias de
   fornecimento, resultados da qualificação e bancos, no mesmo controlador das
   outras telas de Configurações (js/settings/settings-page.js). Fornecedores e
   fichas são carregados à parte só para mostrar onde cada cadastro está em uso.

   Bancos são compartilhados entre módulos e só ADMINISTRATOR altera (regra do
   SecurityConfig): para os demais a seção fica só de consulta, com um aviso.
   ========================================================================== */

import { initSettingsPage } from '../settings/settings-page.js';
import { simpleNameSection, primaryCell, statusBadge, tag } from '../settings/sections.js';
import { isAdmin } from '../shell.js';
import { intFormat } from '../format.js';

// Mesmo id fixo do SupplierQualificationService: só "Aprovado" dispensa a observação do resultado
const APPROVED_RESULT_ID = 1;

const capitalize = (text) => text.charAt(0).toUpperCase() + text.slice(1);
const plural = (n, one, many) => `${intFormat.format(n)} ${n === 1 ? one : many}`;

// Mensagens com a concordância do cadastro ("Categoria cadastrada", "Banco cadastrado")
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

/* Uso nos fornecedores e fichas -------------------------------------------- */

// Quantos fornecedores ativos e fichas usam o cadastro (null enquanto os dados de apoio não chegam)
function usageOf(row, ctx, { supplierKey, qualificationKey }) {
    const { suppliers, qualifications } = ctx.extras;
    if ((supplierKey && !suppliers) || (qualificationKey && !qualifications)) return null;
    const count = (rows, key) => (key && rows ? rows.filter((item) => item.isActive !== false && item[key] === row.id).length : 0);
    return { suppliers: count(suppliers, supplierKey), qualifications: count(qualifications, qualificationKey) };
}

function usageText(usage) {
    const parts = [];
    if (usage.suppliers) parts.push(plural(usage.suppliers, 'fornecedor', 'fornecedores'));
    if (usage.qualifications) parts.push(plural(usage.qualifications, 'ficha', 'fichas'));
    return parts.join(' e ');
}

function usageColumn(keys) {
    return (ctx) => ({
        label: 'Em uso',
        className: 'col-nowrap',
        render: (row) => {
            const usage = usageOf(row, ctx, keys);
            const cell = document.createElement('span');
            if (!usage) {
                cell.className = 'usage usage--idle';
                cell.textContent = '–';
                return cell;
            }
            const text = usageText(usage);
            cell.className = text ? 'usage' : 'usage usage--none';
            cell.textContent = text || 'Sem uso';
            return cell;
        },
    });
}

// Texto da confirmação de desativar: o que muda para quem já usa o cadastro
function deactivateEffect(keys, { pronoun, newUse }) {
    const object = pronoun === 'ela' ? 'a' : 'o';
    return (row, ctx) => {
        const usage = usageOf(row, ctx, keys);
        const text = usage && usageText(usage);
        const keep = text ? ` Continua valendo para quem já ${object} usa: ${text}.` : '';
        return `${capitalize(pronoun)} deixa de aparecer como opção ${newUse}.${keep} Você pode reativar quando quiser.`;
    };
}

function supplierSection({ keys, feminine = false, newUse, extraColumns = () => [], ...config }) {
    const pronoun = feminine ? 'ela' : 'ele';
    return simpleNameSection({
        modalSize: 'md',
        extraColumns: (ctx) => [...extraColumns(ctx), usageColumn(keys)(ctx)],
        deactivateEffect: deactivateEffect(keys, { pronoun, newUse }),
        reactivateEffect: `${capitalize(pronoun)} volta a aparecer como opção ${newUse}.`,
        messages: messages(config.singular, feminine),
        ...config,
    });
}

/* Categorias de fornecimento ----------------------------------------------- */

const categoriesSection = supplierSection({
    id: 'categorias',
    title: 'Categorias de fornecimento',
    navDescription: 'O que cada fornecedor entrega',
    description: 'A categoria resume o produto ou serviço fornecido e é obrigatória no cadastro do fornecedor.',
    icon: 'package',
    endpoint: 'api/supply-categories',
    singular: 'categoria',
    plural: 'categorias',
    feminine: true,
    newLabel: 'Nova categoria',
    nameLabel: 'Categoria',
    namePlaceholder: 'Ex.: Material de escritório',
    nameMaxLength: 255,
    searchPlaceholder: 'Buscar categoria',
    keys: { supplierKey: 'supplyCategoryId' },
    newUse: 'no cadastro de fornecedores',
});

/* Resultados da qualificação ----------------------------------------------- */

// Observação do resultado: opcional só no "Aprovado" (regra do backend)
function notesColumn() {
    return {
        label: 'Observação na ficha',
        className: 'col-nowrap',
        render: (row) => {
            const required = row.id !== APPROVED_RESULT_ID;
            const cell = document.createElement('span');
            cell.className = `notes-rule${required ? ' notes-rule--required' : ''}`;
            cell.textContent = required ? 'Obrigatória' : 'Opcional';
            return cell;
        },
    };
}

const resultsSection = supplierSection({
    id: 'resultados',
    title: 'Resultados da qualificação',
    navDescription: 'Desfecho da avaliação',
    description: 'O resultado registra o desfecho da ficha de qualificação. Fora do Aprovado, a ficha exige uma observação.',
    icon: 'check',
    endpoint: 'api/qualification-results',
    singular: 'resultado',
    plural: 'resultados',
    newLabel: 'Novo resultado',
    nameLabel: 'Resultado',
    namePlaceholder: 'Ex.: Aprovado com restrição',
    nameMaxLength: 100,
    modalSize: 'sm',
    searchPlaceholder: 'Buscar resultado',
    keys: { qualificationKey: 'resultId' },
    newUse: 'nas fichas de qualificação',
    extraColumns: () => [notesColumn()],
    // O backend identifica o "Aprovado" pelo id; renomear ou desativar mudaria a regra de todas as fichas
    protectedReason: (row) => (row.id === APPROVED_RESULT_ID
        ? 'O resultado Aprovado é usado pelo sistema para dispensar a observação e não pode ser alterado.'
        : null),
    formDescription: () => 'Todo resultado novo exige uma observação na ficha; só o Aprovado dispensa.',
});

/* Bancos ------------------------------------------------------------------- */

const onlyDigits = (text) => String(text ?? '').replace(/\D/g, '');
const BANK_CODE_MASK = { format: (text) => onlyDigits(text).slice(0, 3), parse: (text) => onlyDigits(text) || null };
const ADMIN_ONLY = 'Bancos são compartilhados entre módulos: só administradores alteram.';
const bankKeys = { supplierKey: 'bankId' };

const banksSection = {
    ...supplierSection({
        id: 'bancos',
        title: 'Bancos',
        navDescription: 'Contas de pagamento',
        description: 'Os bancos aparecem nos dados bancários do fornecedor, identificados pelo código COMPE.',
        icon: 'landmark',
        endpoint: 'api/banks',
        singular: 'banco',
        plural: 'bancos',
        newLabel: 'Novo banco',
        nameLabel: 'Nome do banco',
        searchPlaceholder: 'Buscar por código ou nome',
        keys: bankKeys,
        newUse: 'nos dados bancários dos fornecedores',
    }),

    displayName: (row) => `${row.code} - ${row.name}`,
    searchText: (row) => `${row.code} ${row.name}`,

    columns: (ctx) => [
        {
            label: 'Código',
            className: 'col-nowrap',
            render: (row) => {
                const code = document.createElement('span');
                code.className = 'bank-code';
                code.textContent = row.code;
                return code;
            },
        },
        {
            label: 'Banco',
            render: (row) => primaryCell({
                title: row.name,
                tags: isAdmin(ctx.user) ? [] : [tag('Só consulta', 'lock')],
            }),
        },
        usageColumn(bankKeys)(ctx),
        { label: 'Status', render: statusBadge },
    ],

    formFields: () => [
        {
            name: 'code', label: 'Código', required: true, maxLength: 3, placeholder: '000', autocomplete: 'off',
            mask: BANK_CODE_MASK, help: 'Código COMPE, 3 dígitos.',
            validate: (value) => (value.length === 3 ? null : 'Informe os 3 dígitos do código.'),
        },
        { name: 'name', label: 'Nome do banco', required: true, maxLength: 150, placeholder: 'Ex.: Banco do Brasil', autocomplete: 'off' },
    ],
    valuesFrom: (row) => ({ code: row.code, name: row.name }),

    canCreate: (ctx) => isAdmin(ctx.user),
    note: (ctx) => (ctx.user && !isAdmin(ctx.user) ? `${ADMIN_ONLY} Peça a um administrador para cadastrar ou corrigir um banco.` : null),
    editBlockedReason: (row, ctx) => (isAdmin(ctx.user) ? null : ADMIN_ONLY),
    toggleBlockedReason: (row, ctx) => (isAdmin(ctx.user) ? null : ADMIN_ONLY),
};

initSettingsPage([categoriesSection, resultsSection, banksSection], {
    pageTitle: 'Configurações de Fornecedores',
    extras: { suppliers: 'api/suppliers', qualifications: 'api/supplier-qualifications' },
});
