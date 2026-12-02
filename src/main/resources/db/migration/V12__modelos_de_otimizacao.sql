-- Modelos de otimização intercambiáveis (Gê et al., 2023; TBPP-BUD de Silva, 2026).
-- Dados opcionais da instância, que cada modelo usa se precisar, e o modelo que gerou cada plano.
ALTER TABLE medicamento ADD COLUMN estabilidade_horas DOUBLE PRECISION;
ALTER TABLE aplicacao ADD COLUMN horario_previsto TIME;
ALTER TABLE otimizacao ADD COLUMN modelo VARCHAR(30);
