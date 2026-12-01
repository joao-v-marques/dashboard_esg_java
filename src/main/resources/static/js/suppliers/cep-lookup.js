/* ==========================================================================
   cep-lookup.js — preenche o endereço a partir do CEP (ViaCEP, direto do
   navegador; o serviço aceita CORS e não recebe cookies da aplicação).

   Com os 8 dígitos digitados, consulta o CEP e preenche rua, bairro, cidade,
   UF e complemento. Só escreve em campo vazio ou que ele mesmo preencheu
   antes, então nada que a pessoa digitou é sobrescrito; trocar o CEP atualiza
   o que veio do CEP anterior. Falha ou CEP inexistente só geram um aviso: o
   endereço continua editável à mão.
   ========================================================================== */

import { onlyDigits } from './supplier-format.js';

const ENDPOINT = (cep) => `https://viacep.com.br/ws/${cep}/json/`;
const TIMEOUT_MS = 6000;

// Campo da resposta do ViaCEP -> nome do campo no formulário
const TARGETS = {
    logradouro: 'supplier.street',
    complemento: 'supplier.complement',
    bairro: 'supplier.neighborhood',
    localidade: 'supplier.city',
    uf: 'supplier.state',
};

const MESSAGES = {
    loading: 'Buscando endereço...',
    filled: 'Endereço preenchido pelo CEP. Confira e informe o número.',
    partial: 'CEP geral da cidade: informe rua e bairro.',
    notFound: 'CEP não encontrado. Confira os números ou preencha o endereço.',
    failed: 'Não foi possível consultar o CEP agora. Preencha o endereço manualmente.',
};

/**
 * Liga a busca ao campo supplier.zipCode do formulário.
 * Devolve { reset() } para limpar o aviso e a memória do que foi preenchido.
 */
export function setupCepLookup(form) {
    const input = form.elements['supplier.zipCode'];
    const status = form.querySelector('[data-cep-status]');
    const filled = {}; // nome do campo -> valor que veio do CEP
    let lastCep = null;
    let requestId = 0;
    let controller = null;

    input.addEventListener('input', () => {
        const cep = onlyDigits(input.value);
        if (cep.length === 8) {
            if (cep !== lastCep) lookup(cep);
            return;
        }
        // CEP incompleto de novo: cancela a busca em andamento e some com o aviso
        lastCep = null;
        cancel();
        setStatus(null);
    });

    function cancel() {
        requestId++;
        controller?.abort();
        controller = null;
        input.removeAttribute('aria-busy');
    }

    async function lookup(cep) {
        cancel();
        lastCep = cep;
        const id = requestId;
        controller = new AbortController();
        const timer = setTimeout(() => controller?.abort(), TIMEOUT_MS);
        input.setAttribute('aria-busy', 'true');
        setStatus('loading', MESSAGES.loading);

        try {
            const response = await fetch(ENDPOINT(cep), { signal: controller.signal, credentials: 'omit' });
            if (!response.ok) throw new Error(`HTTP ${response.status}`);
            const data = await response.json();
            if (id !== requestId) return; // outro CEP foi digitado nesse meio-tempo

            if (data.erro) {
                setStatus('warning', MESSAGES.notFound);
                return;
            }
            apply(data);
            setStatus('ok', data.logradouro ? MESSAGES.filled : MESSAGES.partial);
            focusNext(data);
        } catch {
            if (id !== requestId) return;
            setStatus('warning', MESSAGES.failed);
        } finally {
            clearTimeout(timer);
            if (id === requestId) {
                controller = null;
                input.removeAttribute('aria-busy');
            }
        }
    }

    function apply(data) {
        Object.entries(TARGETS).forEach(([key, name]) => {
            const control = form.elements[name];
            const value = String(data[key] ?? '').trim();
            const current = control.value.trim();
            const ownedByCep = current === '' || current === filled[name];

            if (!ownedByCep) return;
            if (!value) {
                // O CEP novo não traz este dado: apaga só o que veio do CEP anterior
                if (filled[name] && current === filled[name]) setValue(control, '');
                delete filled[name];
                return;
            }
            if (control.tagName === 'SELECT' && !control.querySelector(`option[value="${CSS.escape(value)}"]`)) return;

            const text = control.maxLength > 0 ? value.slice(0, control.maxLength) : value;
            setValue(control, text);
            filled[name] = text;
            flash(control);
        });
    }

    // Dispara os mesmos eventos da digitação: limpa erro do campo e atualiza o resumo
    function setValue(control, value) {
        control.value = value;
        control.dispatchEvent(new Event('input', { bubbles: true }));
        control.dispatchEvent(new Event('change', { bubbles: true }));
    }

    function flash(control) {
        control.classList.remove('is-autofilled');
        void control.offsetWidth; // reinicia a animação
        control.classList.add('is-autofilled');
    }

    // Quem acabou de digitar o CEP segue para o que falta: número (ou rua, em CEP geral)
    function focusNext(data) {
        if (document.activeElement !== input) return;
        const next = form.elements[data.logradouro ? 'supplier.number' : 'supplier.street'];
        if (next && next.value.trim() === '') next.focus();
    }

    function setStatus(tone, message) {
        status.hidden = !message;
        status.textContent = message ?? '';
        status.className = `cep-status${tone ? ` cep-status--${tone}` : ''}`;
    }

    return {
        reset() {
            cancel();
            lastCep = null;
            Object.keys(filled).forEach((name) => delete filled[name]);
            setStatus(null);
        },
    };
}
