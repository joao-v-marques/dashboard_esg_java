-- Migration para adicionar as tabelas do módulo de energia (consumo, geração distribuída e faturas)

-- Modelo: cada unidade (units) tem uma ou mais unidades consumidoras (UC) na distribuidora.
-- Cada UC recebe uma fatura por mês (energy_bills) com as leituras do medidor e os itens cobrados
-- (energy_bill_items). As usinas (energy_generation_plants) ficam numa UC, onde injetam energia, e os
-- créditos gerados abatem o consumo da própria UC ou de outras (energy_credit_allocations).

-- Indicadores:
--   - Energia gerada = injected_kwh da fatura da UC da usina (ou gross_generation_kwh de
--     energy_generation_records, quando houver leitura do inversor)
--   - % renovável    = soma dos kWh dos itens de compensação vindos de usina com fonte renovável
--                      / soma de consumed_kwh das faturas

-- Tabela de fontes de energia das usinas, define se a fonte é renovável
CREATE TABLE energy_source_types (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    name VARCHAR(100) NOT NULL UNIQUE,
    code VARCHAR(30) NOT NULL UNIQUE,
    is_renewable BOOLEAN NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

INSERT INTO energy_source_types (name, code, is_renewable)
VALUES
    ('Solar fotovoltaica', 'SOLAR', true),
    ('Eólica', 'WIND', true),
    ('Hidrelétrica', 'HYDRO', true),
    ('Biomassa', 'BIOMASS', true),
    ('Gerador a diesel', 'DIESEL', false);

-- Tabela de unidades consumidoras (UC) na distribuidora. Uma unidade pode ter mais de uma UC
CREATE TABLE energy_consumer_units (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    unit_id INT NOT NULL, -- FK tabela units
    name VARCHAR(150) NOT NULL UNIQUE,
    installation_number VARCHAR(30) UNIQUE, -- Nº da instalação/UC na fatura da distribuidora
    distributor_name VARCHAR(150), -- Distribuidora (concessionária)

    -- Tipo de ligação: define o custo de disponibilidade (mínimo faturado que não pode ser compensado)
    -- SINGLE_PHASE = 30 kWh, TWO_PHASE = 50 kWh, THREE_PHASE = 100 kWh
    connection_type VARCHAR(20) NOT NULL,
    meter_multiplier NUMERIC(10, 3) NOT NULL DEFAULT 1, -- Constante de multiplicação atual do medidor (sugestão para a próxima fatura)

    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- FOREIGN KEYS
    CONSTRAINT fk_consumer_unit_unit FOREIGN KEY (unit_id) REFERENCES units(id),

    -- Constraints de CHECK
    CONSTRAINT ck_consumer_unit_connection CHECK (connection_type IN ('SINGLE_PHASE', 'TWO_PHASE', 'THREE_PHASE')),
    CONSTRAINT ck_consumer_unit_multiplier CHECK (meter_multiplier > 0)
);

CREATE INDEX idx_consumer_units_unit ON energy_consumer_units(unit_id);

-- Inserção inicial das UCs da planilha de energia (nº da instalação e distribuidora preenchidos depois pela tela)
INSERT INTO energy_consumer_units (unit_id, name, connection_type, meter_multiplier)
VALUES
    ((SELECT id FROM units WHERE code = 'SEDE'), 'Sede Administrativa', 'THREE_PHASE', 80),
    ((SELECT id FROM units WHERE code = 'CM'), 'Centro Médico', 'THREE_PHASE', 40),
    ((SELECT id FROM units WHERE code = 'EVB'), 'Espaço Viver Bem', 'THREE_PHASE', 40);

-- Tabela de usinas de geração distribuída (GD). A usina fica atrás do medidor da UC onde injeta energia
CREATE TABLE energy_generation_plants (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    name VARCHAR(150) NOT NULL UNIQUE,
    code VARCHAR(20) NOT NULL UNIQUE,
    consumer_unit_id INT NOT NULL, -- FK tabela energy_consumer_units: UC onde a usina está instalada
    source_type_id INT NOT NULL, -- FK tabela energy_source_types
    installed_capacity_kwp NUMERIC(10, 2), -- Potência instalada em kWp
    commissioning_date DATE, -- Data de inauguração (início da compensação)

    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- FOREIGN KEYS
    CONSTRAINT fk_plant_consumer_unit FOREIGN KEY (consumer_unit_id) REFERENCES energy_consumer_units(id),
    CONSTRAINT fk_plant_source_type FOREIGN KEY (source_type_id) REFERENCES energy_source_types(id),

    -- Constraints de CHECK
    CONSTRAINT ck_plant_capacity CHECK (installed_capacity_kwp IS NULL OR installed_capacity_kwp > 0)
);

CREATE INDEX idx_plants_consumer_unit ON energy_generation_plants(consumer_unit_id);
CREATE INDEX idx_plants_source_type ON energy_generation_plants(source_type_id);

-- Inserção inicial das duas usinas solares da planilha
INSERT INTO energy_generation_plants (name, code, consumer_unit_id, source_type_id)
VALUES
    ('Usina GD I - Espaço Viver Bem', 'GD1',
        (SELECT id FROM energy_consumer_units WHERE name = 'Espaço Viver Bem'),
        (SELECT id FROM energy_source_types WHERE code = 'SOLAR')),
    ('Usina GD II - Sede Administrativa', 'GD2',
        (SELECT id FROM energy_consumer_units WHERE name = 'Sede Administrativa'),
        (SELECT id FROM energy_source_types WHERE code = 'SOLAR'));

-- Tabela de rateio de créditos cadastrado na distribuidora: quanto (%) da sobra de cada usina vai para cada UC beneficiária.
-- Histórico por vigência: um rateio novo encerra o anterior (valid_until) em vez de alterá-lo
CREATE TABLE energy_credit_allocations (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    generation_plant_id INT NOT NULL, -- FK tabela energy_generation_plants
    beneficiary_consumer_unit_id INT NOT NULL, -- FK tabela energy_consumer_units: UC que recebe os créditos
    percentage NUMERIC(5, 2) NOT NULL, -- Soma por usina e vigência até 100% (validado na aplicação)
    valid_from DATE NOT NULL,
    valid_until DATE, -- NULL = vigente
    notes TEXT,

    inserted_by INT NOT NULL, -- FK users
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    updated_by INT, -- FK users

    -- FOREIGN KEYS
    CONSTRAINT fk_allocation_plant FOREIGN KEY (generation_plant_id) REFERENCES energy_generation_plants(id),
    CONSTRAINT fk_allocation_beneficiary FOREIGN KEY (beneficiary_consumer_unit_id) REFERENCES energy_consumer_units(id),
    CONSTRAINT fk_allocation_inserted_by FOREIGN KEY (inserted_by) REFERENCES users(id),
    CONSTRAINT fk_allocation_updated_by FOREIGN KEY (updated_by) REFERENCES users(id),

    -- Constraints de CHECK
    CONSTRAINT ck_allocation_percentage CHECK (percentage > 0 AND percentage <= 100),
    CONSTRAINT ck_allocation_period CHECK (valid_until IS NULL OR valid_until >= valid_from),
    CONSTRAINT uq_allocation UNIQUE (generation_plant_id, beneficiary_consumer_unit_id, valid_from)
);

CREATE INDEX idx_allocations_beneficiary ON energy_credit_allocations(beneficiary_consumer_unit_id);

-- Tabela de faturas de energia: uma por UC e competência, com as leituras do medidor bidirecional
CREATE TABLE energy_bills (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    consumer_unit_id INT NOT NULL, -- FK tabela energy_consumer_units
    reference_month DATE NOT NULL, -- Competência, sempre no dia 1 do mês
    due_date DATE, -- Vencimento

    -- Medidor: kWh = (leitura atual - leitura anterior) x constante de multiplicação
    meter_multiplier NUMERIC(10, 3) NOT NULL, -- Constante usada nesta fatura (muda se o medidor for trocado)
    consumption_previous_reading NUMERIC(12, 3) NOT NULL,
    consumption_current_reading NUMERIC(12, 3) NOT NULL,
    injection_previous_reading NUMERIC(12, 3), -- NULL quando a UC não tem usina
    injection_current_reading NUMERIC(12, 3),

    -- kWh calculados pela aplicação a partir das leituras; ficam gravados para permitir correção manual
    -- quando há troca de medidor no meio do mês
    consumed_kwh NUMERIC(12, 3) NOT NULL, -- Energia consumida da rede
    injected_kwh NUMERIC(12, 3), -- Energia injetada na rede (líquida, sem o autoconsumo da usina)

    credit_balance_kwh NUMERIC(12, 3), -- Saldo de créditos informado na fatura pela distribuidora
    total_amount NUMERIC(12, 2) NOT NULL, -- Valor a pagar (R$)
    file_id INT UNIQUE, -- FK tabela stored_files: PDF da fatura
    notes TEXT,

    inserted_by INT NOT NULL, -- FK users
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    updated_by INT, -- FK users

    -- FOREIGN KEYS
    CONSTRAINT fk_bill_consumer_unit FOREIGN KEY (consumer_unit_id) REFERENCES energy_consumer_units(id),
    CONSTRAINT fk_bill_file FOREIGN KEY (file_id) REFERENCES stored_files(id),
    CONSTRAINT fk_bill_inserted_by FOREIGN KEY (inserted_by) REFERENCES users(id),
    CONSTRAINT fk_bill_updated_by FOREIGN KEY (updated_by) REFERENCES users(id),

    -- Constraints de CHECK
    CONSTRAINT ck_bill_reference_month CHECK (EXTRACT(DAY FROM reference_month) = 1),
    CONSTRAINT ck_bill_multiplier CHECK (meter_multiplier > 0),
    CONSTRAINT ck_bill_consumption_reading CHECK (consumption_current_reading >= consumption_previous_reading),
    CONSTRAINT ck_bill_injection_reading CHECK (
        (injection_previous_reading IS NULL AND injection_current_reading IS NULL)
        OR (injection_previous_reading IS NOT NULL AND injection_current_reading IS NOT NULL
            AND injection_current_reading >= injection_previous_reading)
    ),
    CONSTRAINT ck_bill_consumed_kwh CHECK (consumed_kwh >= 0),
    CONSTRAINT ck_bill_injected_kwh CHECK (injected_kwh IS NULL OR injected_kwh >= 0),
    CONSTRAINT ck_bill_injected_requires_reading CHECK (injected_kwh IS NULL OR injection_current_reading IS NOT NULL),
    CONSTRAINT ck_bill_credit_balance CHECK (credit_balance_kwh IS NULL OR credit_balance_kwh >= 0),
    CONSTRAINT uq_bill_consumer_unit_month UNIQUE (consumer_unit_id, reference_month) -- UMA FATURA POR UC POR COMPETÊNCIA
);

-- A unique (consumer_unit_id, reference_month) já atende a busca por UC; este atende o dashboard por período
CREATE INDEX idx_bills_reference_month ON energy_bills(reference_month);

-- Tabela dos tipos de item da fatura. A categoria diz como o item entra nos indicadores:
--   CONSUMPTION  = energia consumida (com ou sem imposto)
--   COMPENSATION = energia abatida por créditos de GD (kWh positivo, valor negativo)
--   ADJUSTMENT   = ajustes da distribuidora
--   CHARGE       = encargos sem energia (iluminação pública, bandeiras, outros)
CREATE TABLE energy_bill_item_types (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    name VARCHAR(100) NOT NULL UNIQUE,
    code VARCHAR(30) NOT NULL UNIQUE,
    category VARCHAR(20) NOT NULL,
    counts_in_total BOOLEAN NOT NULL DEFAULT TRUE, -- FALSE = informativo, não soma no valor a pagar
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- Constraints de CHECK
    CONSTRAINT ck_bill_item_type_category CHECK (category IN ('CONSUMPTION', 'COMPENSATION', 'ADJUSTMENT', 'CHARGE'))
);

-- Bandeiras entram como informativas porque a planilha não as soma no valor a pagar (confirmar com a área)
INSERT INTO energy_bill_item_types (name, code, category, counts_in_total)
VALUES
    ('Consumo tributado', 'TAXED_CONSUMPTION', 'CONSUMPTION', true),
    ('Custo de disponibilidade', 'AVAILABILITY_COST', 'CONSUMPTION', true),
    ('Consumo SCEE (isento de impostos)', 'SCEE_CONSUMPTION', 'CONSUMPTION', true),
    ('Energia compensada GD', 'GD_COMPENSATION', 'COMPENSATION', true),
    ('Energia compensada adicional', 'ADDITIONAL_COMPENSATION', 'COMPENSATION', true),
    ('Ajuste de custo de disponibilidade', 'AVAILABILITY_ADJUSTMENT', 'ADJUSTMENT', true),
    ('Contribuição de iluminação pública', 'PUBLIC_LIGHTING', 'CHARGE', true),
    ('Adicional bandeira amarela', 'YELLOW_FLAG', 'CHARGE', false),
    ('Adicional bandeira vermelha', 'RED_FLAG', 'CHARGE', false),
    ('Outros', 'OTHER', 'CHARGE', true);

-- Tabela dos itens (linhas) de cada fatura
CREATE TABLE energy_bill_items (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    bill_id INT NOT NULL, -- FK tabela energy_bills
    item_type_id INT NOT NULL, -- FK tabela energy_bill_item_types
    generation_plant_id INT, -- FK tabela energy_generation_plants: origem dos créditos (obrigatório em COMPENSATION, validado na aplicação)
    description VARCHAR(255), -- Texto como aparece na fatura

    kwh NUMERIC(12, 3), -- NULL em encargos sem energia
    unit_price NUMERIC(14, 8), -- Tarifa como aparece na fatura (R$/kWh)
    amount NUMERIC(12, 2) NOT NULL, -- Valor (R$), negativo nas compensações

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    -- FOREIGN KEYS
    CONSTRAINT fk_bill_item_bill FOREIGN KEY (bill_id) REFERENCES energy_bills(id) ON DELETE CASCADE,
    CONSTRAINT fk_bill_item_type FOREIGN KEY (item_type_id) REFERENCES energy_bill_item_types(id),
    CONSTRAINT fk_bill_item_plant FOREIGN KEY (generation_plant_id) REFERENCES energy_generation_plants(id),

    -- Constraints de CHECK
    CONSTRAINT ck_bill_item_kwh CHECK (kwh IS NULL OR kwh >= 0),
    CONSTRAINT ck_bill_item_unit_price CHECK (unit_price IS NULL OR kwh IS NOT NULL), -- tarifa só faz sentido com kWh
    CONSTRAINT uq_bill_item UNIQUE NULLS NOT DISTINCT (bill_id, item_type_id, generation_plant_id) -- um item de cada tipo por fatura (e por usina, nas compensações)
);

CREATE INDEX idx_bill_items_type ON energy_bill_items(item_type_id);
CREATE INDEX idx_bill_items_plant ON energy_bill_items(generation_plant_id) WHERE generation_plant_id IS NOT NULL;

-- Tabela de geração bruta da usina (leitura do inversor). Opcional: sem registro, a energia gerada é o injected_kwh da fatura
CREATE TABLE energy_generation_records (
    id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,

    generation_plant_id INT NOT NULL, -- FK tabela energy_generation_plants
    reference_month DATE NOT NULL, -- Competência, sempre no dia 1 do mês
    gross_generation_kwh NUMERIC(12, 3) NOT NULL, -- Geração total, incluindo o autoconsumo que não passa pelo medidor
    notes TEXT,

    inserted_by INT NOT NULL, -- FK users
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ,
    updated_by INT, -- FK users

    -- FOREIGN KEYS
    CONSTRAINT fk_generation_plant FOREIGN KEY (generation_plant_id) REFERENCES energy_generation_plants(id),
    CONSTRAINT fk_generation_inserted_by FOREIGN KEY (inserted_by) REFERENCES users(id),
    CONSTRAINT fk_generation_updated_by FOREIGN KEY (updated_by) REFERENCES users(id),

    -- Constraints de CHECK
    CONSTRAINT ck_generation_reference_month CHECK (EXTRACT(DAY FROM reference_month) = 1),
    CONSTRAINT ck_generation_kwh CHECK (gross_generation_kwh >= 0),
    CONSTRAINT uq_generation_plant_month UNIQUE (generation_plant_id, reference_month)
);

CREATE INDEX idx_generation_reference_month ON energy_generation_records(reference_month);

-- 1 ROLE PARA ACESSAR APENAS O MÓDULO DE ENERGIA
INSERT INTO roles (name)
VALUES ('EMPLOYEE_ENERGY');
