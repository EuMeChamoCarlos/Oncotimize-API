package br.edu.ufersa.pw.agendaoncologica.domain.otimizacao;

import br.edu.ufersa.pw.agendaoncologica.domain.frascos.Frascos;
import br.edu.ufersa.pw.agendaoncologica.domain.medicamento.Medicamento;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;

// Só leitura por ora: nada grava consumo empírico (tabela da V3, à espera do registro diário da farmácia).
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "consumo_empirico",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_consumo_empirico",
                columnNames = {"medicamento_id", "data_referencia", "apresentacao_id"}))
public class ConsumoEmpirico {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "medicamento_id", nullable = false)
    private Medicamento medicamento;

    @Column(name = "data_referencia", nullable = false)
    private LocalDate dataReferencia;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "apresentacao_id", nullable = false)
    private Frascos apresentacao;

    @Column(nullable = false)
    private Integer quantidade;

    @Column(name = "custo_unitario", nullable = false, precision = 19, scale = 4)
    private BigDecimal custoUnitario;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();
}
