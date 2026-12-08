package br.edu.ufersa.pw.agendaoncologica.application.usecases.otimizacao;

import br.edu.ufersa.pw.agendaoncologica.domain.exception.EstoqueInsuficienteException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.RecursoDuplicadoException;
import br.edu.ufersa.pw.agendaoncologica.domain.exception.RecursoNaoEncontradoException;
import br.edu.ufersa.pw.agendaoncologica.domain.frascos.Frascos;
import br.edu.ufersa.pw.agendaoncologica.domain.frascos.FrascosRepository;
import br.edu.ufersa.pw.agendaoncologica.domain.medicamento.Medicamento;
import br.edu.ufersa.pw.agendaoncologica.domain.medicamento.MedicamentoRepository;
import br.edu.ufersa.pw.agendaoncologica.domain.otimizacao.Otimizacao;
import br.edu.ufersa.pw.agendaoncologica.domain.otimizacao.OtimizacaoRepository;
import br.edu.ufersa.pw.agendaoncologica.domain.otimizacao.StatusOtimizacao;
import br.edu.ufersa.pw.agendaoncologica.domain.prescricao.Prescricao;
import br.edu.ufersa.pw.agendaoncologica.domain.prescricao.PrescricaoRepository;
import br.edu.ufersa.pw.agendaoncologica.domain.prescricao.StatusPrescricao;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.LinhaDeBase;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Alocacao;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Apresentacao;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Catalogo;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Dose;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Instancia;
import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Plano;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Caso de uso: otimizar o fracionamento de um medicamento num dia (instância do artigo).
 * Pacientes = prescrições APTO do dia; tipos = apresentações do medicamento. O modelo vem da configuração
 * ({@link ModeloFracionamento}); este caso de uso só monta a instância e grava o resultado.
 */
@Service
public class OtimizarDiaUseCase {

    private final MedicamentoRepository medicamentoRepository;
    private final PrescricaoRepository prescricaoRepository;
    private final FrascosRepository frascosRepository;
    private final OtimizacaoRepository otimizacaoRepository;
    private final ModeloFracionamento modelo;

    public OtimizarDiaUseCase(
            MedicamentoRepository medicamentoRepository,
            PrescricaoRepository prescricaoRepository,
            FrascosRepository frascosRepository,
            OtimizacaoRepository otimizacaoRepository,
            ModeloFracionamento modelo) {
        this.medicamentoRepository = medicamentoRepository;
        this.prescricaoRepository = prescricaoRepository;
        this.frascosRepository = frascosRepository;
        this.otimizacaoRepository = otimizacaoRepository;
        this.modelo = modelo;
    }

    @Transactional
    public Otimizacao executar(UUID medicamentoId, LocalDate data) {
        // Preparo do dia já confirmado: um plano novo nunca poderia ser confirmado (ConfirmarOtimizacaoUseCase
        // recusa o segundo com o mesmo 409). Falha aqui, antes de rodar o solver.
        if (otimizacaoRepository.existsByMedicamentoIdAndDataReferenciaAndStatus(
                medicamentoId, data, StatusOtimizacao.CONFIRMADA)) {
            throw new RecursoDuplicadoException("Plano confirmado", "medicamento e data", data.toString());
        }
        return otimizacaoRepository.save(montar(medicamentoId, data));
    }

    /**
     * Calcula o plano sem gravar (a prévia do painel usa o mesmo cálculo, então os números batem com o plano gerado).
     * Quem chama precisa de uma transação: a entidade aponta para prescrições e frascos carregados.
     */
    public Otimizacao montar(UUID medicamentoId, LocalDate data) {
        Medicamento medicamento = medicamentoRepository.findById(medicamentoId)
                .orElseThrow(() -> new RecursoNaoEncontradoException("Medicamento", medicamentoId));

        List<Prescricao> prescricoes = prescricaoRepository.buscarDoDia(medicamentoId, data, StatusPrescricao.APTO);
        if (prescricoes.isEmpty()) {
            throw new RecursoNaoEncontradoException("Prescrição APTO", "medicamento=" + medicamentoId + " data=" + data);
        }
        List<Frascos> frascos = frascosRepository.findByMedicamentoId(medicamentoId);

        List<Dose> doses = prescricoes.stream()
                .map(p -> new Dose(p.getDoseMg(), p.getAplicacao() == null ? null : p.getAplicacao().getHorarioPrevisto()))
                .toList();
        List<Apresentacao> tipos = frascos.stream()
                .map(f -> new Apresentacao(f.getVolumeMg(), f.getCusto(), f.getQuantidadeEstoque()))
                .toList();
        Instancia instancia = new Instancia(doses, new Catalogo(tipos, medicamento.getEstabilidadeHoras()));

        // Pré-condição da patente BR102024012896 [0029]: estoque total cobre a demanda do dia.
        if (instancia.capacidadeMg() + 1e-6 < instancia.demandaMg()) {
            throw new EstoqueInsuficienteException(medicamentoId, instancia.demandaMg(), instancia.capacidadeMg());
        }

        Plano plano = modelo.resolver(instancia);
        BigDecimal custoOtimizado = dinheiro(plano.custoTotal());
        BigDecimal custoSemCompartilhar = dinheiro(LinhaDeBase.semCompartilhar(
                prescricoes.stream().map(Prescricao::getDoseMg).toList(), tipos));

        Otimizacao otimizacao = new Otimizacao(medicamento, data, custoOtimizado, plano.sobraMg(),
                custoSemCompartilhar.subtract(custoOtimizado), modelo.nome());
        for (Alocacao a : plano.alocacoes()) {
            otimizacao.adicionarAlocacao(prescricoes.get(a.paciente()), frascos.get(a.tipo()),
                    a.numero() + 1, a.fracao());
        }
        return otimizacao;
    }

    private static BigDecimal dinheiro(double valor) {
        return BigDecimal.valueOf(valor).setScale(4, RoundingMode.HALF_UP);
    }
}
