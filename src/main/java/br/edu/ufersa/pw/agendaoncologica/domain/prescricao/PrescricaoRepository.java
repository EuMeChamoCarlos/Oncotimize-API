package br.edu.ufersa.pw.agendaoncologica.domain.prescricao;

import br.edu.ufersa.pw.agendaoncologica.domain.protocolo.Aplicacao;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.JoinType;
import jakarta.persistence.criteria.Predicate;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface PrescricaoRepository
        extends JpaRepository<Prescricao, UUID>, JpaSpecificationExecutor<Prescricao> {

    boolean existsByCodigoPrescricaoAndMedicamentoId(String codigoPrescricao, UUID medicamentoId);

    boolean existsByMedicamentoId(UUID medicamentoId);

    /** Uma linha por aplicação, medicamento e dia: o não apto remarcado volta com outra prescrição. */
    boolean existsByAplicacaoIdAndMedicamentoIdAndDataPrescricao(UUID aplicacaoId, UUID medicamentoId, LocalDate data);

    boolean existsByAplicacaoProtocoloId(UUID protocoloId);

    /** Todas as linhas (uma por medicamento) de uma prescrição. */
    List<Prescricao> findByCodigoPrescricao(String codigoPrescricao);

    List<Prescricao> findByAplicacaoId(UUID aplicacaoId);

    /**
     * Pacientes i de uma instância do modelo: prescrições do medicamento com o status pedido cujo
     * dia de preparo é {@code data} — a data agendada da aplicação ou, no legado sem aplicação,
     * a data da prescrição. Ordem por código: o plano sai igual a cada execução.
     */
    @Query("""
            select p from Prescricao p left join p.aplicacao a
            where p.medicamento.id = :medicamentoId and p.status = :status
              and ((a is not null and a.dataAgendada = :data) or (a is null and p.dataPrescricao = :data))
            order by p.codigoPrescricao""")
    List<Prescricao> buscarDoDia(@Param("medicamentoId") UUID medicamentoId, @Param("data") LocalDate data,
                                 @Param("status") StatusPrescricao status);

    List<Prescricao> findByAplicacaoIdIn(Collection<UUID> aplicacaoIds);

    /** Legado (sem aplicação) no período: demanda fixa do dia para o planejador da agenda. */
    @Query("""
            select p from Prescricao p
            where p.medicamento.id = :medicamentoId and p.status = :status and p.aplicacao is null
              and p.dataPrescricao between :inicio and :fim""")
    List<Prescricao> buscarLegadoNoPeriodo(@Param("medicamentoId") UUID medicamentoId, @Param("inicio") LocalDate inicio,
                                           @Param("fim") LocalDate fim, @Param("status") StatusPrescricao status);

    /**
     * Filtros opcionais: null ignora o critério. {@code data} é o dia da prescrição na rotina:
     * <ul>
     *   <li>APTO com aplicação: a data agendada da aplicação, o mesmo de {@link #buscarDoDia}. A lista do dia mostra os
     *       pacientes que a otimização usa, também depois de uma remarcação (que muda só a data agendada);</li>
     *   <li>NAO_APTO, ou legado sem aplicação: a data da prescrição. O não apto fica no dia em que foi avaliado; quando
     *       a aplicação é remarcada, ele volta com outra prescrição na data nova, e as duas não se misturam.</li>
     * </ul>
     * Specification em vez de "(:p is null or ...)", que o Postgres rejeita (tipo do parâmetro indeterminado).
     */
    default Page<Prescricao> buscar(LocalDate data, UUID medicamentoId, Pageable pageable) {
        Specification<Prescricao> filtro = (root, query, cb) -> {
            Predicate porDia = cb.conjunction();
            if (data != null) {
                Join<Prescricao, Aplicacao> aplicacao = root.join("aplicacao", JoinType.LEFT);
                Predicate apto = cb.equal(root.get("status"), StatusPrescricao.APTO);
                Predicate temAplicacao = cb.isNotNull(aplicacao.get("id"));
                porDia = cb.or(
                        cb.and(apto, temAplicacao, cb.equal(aplicacao.get("dataAgendada"), data)),
                        cb.and(cb.or(cb.not(apto), cb.not(temAplicacao)), cb.equal(root.get("dataPrescricao"), data)));
            }
            return cb.and(porDia,
                    medicamentoId == null ? cb.conjunction() : cb.equal(root.get("medicamento").get("id"), medicamentoId));
        };
        return findAll(filtro, pageable);
    }
}
