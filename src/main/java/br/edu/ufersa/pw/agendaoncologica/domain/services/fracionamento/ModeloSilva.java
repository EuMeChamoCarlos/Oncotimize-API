package br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento;

import com.google.ortools.Loader;
import com.google.ortools.linearsolver.MPConstraint;
import com.google.ortools.linearsolver.MPObjective;
import com.google.ortools.linearsolver.MPSolver;
import com.google.ortools.linearsolver.MPVariable;
import java.util.ArrayList;
import java.util.List;

/**
 * TBPP-BUD de Silva (2026): empacotamento com janela de estabilidade após a abertura (Beyond-Use Date). Reescrito
 * em Java a partir da formulação do TCC (cap. 5); o código original, em Python, está em
 * github.com/RobertSsil/TBPP-BUD (licença MIT). Só o modelo exato; o GRASP-VNS do trabalho não foi portado.
 *
 * <pre>
 *   min  Σ_k c_k · z_k
 *   s.a. Σ_k x_ik = 1                         ∀ i      (cada dose sai de um único frasco)
 *        Σ_i d_i · x_ik ≤ V_k · z_k           ∀ k      (capacidade; só usa frasco aberto)
 *        τ_k ≤ t_i + M(1 − x_ik)              ∀ i,k    (o frasco abre antes do horário da dose)
 *        t_i ≤ τ_k + Δ + M(1 − x_ik)          ∀ i,k    (e a dose sai dentro da estabilidade Δ)
 *        0 ≤ τ_k ≤ T_max · z_k,  z_k ≥ z_{k+1} entre cópias do mesmo tipo,  x, z ∈ {0,1}
 * </pre>
 *
 * Além da simetria do TCC (z_k ≥ z_{k+1}), a dose de ordem r entre as que cabem no tipo só usa as cópias 0..r dele
 * (quebra de simetria usual do bin packing: não muda o ótimo, só corta soluções repetidas), com as doses em ordem
 * decrescente; e duas desigualdades válidas que apertam a relaxação linear: x_ik ≤ z_k e Σ_k V_k z_k ≥ Σ_i d_i. Sem
 * elas, dias com 20 ou mais pacientes chegavam ao limite de 60 s.
 *
 * Sem horário, todas as doses contam como no mesmo instante; sem estabilidade, ou com Δ maior que o intervalo
 * dos horários, as restrições de tempo são redundantes e saem (como no TCC). A formulação supõe a dose num único
 * frasco: um passo anterior, que não muda o modelo, toma a combinação mais barata de frascos inteiros que cobre a
 * dose ({@link LinhaDeBase#combinacao}), entrega ao paciente todos menos o menor deles e manda ao modelo só o
 * resto, que cabe nesse menor. Com uma apresentação, isso é separar os frascos cheios quando a dose passa do
 * frasco. Como o resto sozinho no seu frasco é uma solução possível, o plano nunca custa mais que a linha de base.
 * Lógica pura, sem Spring e sem banco.
 */
public final class ModeloSilva implements ModeloFracionamento {

    public static final String NOME = "silva";
    private static final double EPS = 1e-6;
    private static final long LIMITE_MS = 60_000;

    static {
        Loader.loadNativeLibraries();
    }

    @Override
    public String nome() {
        return NOME;
    }

    @Override
    public Plano resolver(Instancia instancia) {
        List<Apresentacao> tipos = instancia.apresentacoes();
        double demanda = instancia.demandaMg();
        if (instancia.capacidadeMg() + EPS < demanda) {
            throw new IllegalArgumentException("Estoque total (" + instancia.capacidadeMg() + " mg) menor que a demanda (" + demanda + " mg)");
        }
        int[] restante = tipos.stream().mapToInt(Apresentacao::estoque).toArray();
        int[] proximo = new int[tipos.size()];
        List<FrascoAberto> abertos = new ArrayList<>();
        List<Alocacao> alocacoes = new ArrayList<>();
        double custoFixo = 0;

        // Passo anterior: da combinação mais barata da dose, todos os frascos menos o menor vão inteiros ao paciente.
        List<Integer> pacientes = new ArrayList<>();
        List<Double> resto = new ArrayList<>();
        for (int i = 0; i < instancia.doses().size(); i++) {
            double d = instancia.doses().get(i).doseMg();
            int[] n = LinhaDeBase.combinacao(d, comEstoque(tipos, restante));
            int menor = -1;
            for (int j = 0; j < n.length; j++) {
                if (n[j] > 0 && (menor < 0 || tipos.get(j).volumeMg() < tipos.get(menor).volumeMg())) {
                    menor = j;
                }
            }
            n[menor]--;
            for (int j = 0; j < n.length; j++) {
                for (int c = 0; c < n[j]; c++) {
                    restante[j]--;
                    int numero = proximo[j]++;
                    abertos.add(new FrascoAberto(j, numero));
                    alocacoes.add(new Alocacao(i, j, numero, 1));
                    custoFixo += tipos.get(j).custo();
                    d -= tipos.get(j).volumeMg();
                }
            }
            if (d > EPS) {
                pacientes.add(i);
                resto.add(d);
            }
        }
        // Doses em ordem decrescente: a quebra de simetria abaixo corta mais assim.
        List<Double> restoLido = resto;
        List<Integer> decrescente = new ArrayList<>(java.util.stream.IntStream.range(0, pacientes.size()).boxed().toList());
        decrescente.sort((p1, p2) -> Double.compare(restoLido.get(p2), restoLido.get(p1)));
        pacientes = decrescente.stream().map(pacientes::get).toList();
        resto = decrescente.stream().map(restoLido::get).toList();
        if (pacientes.isEmpty()) {
            return new Plano(custoFixo, sobra(tipos, abertos, demanda), true, abertos, alocacoes);
        }

        // Horários em minutos, relativos ao primeiro; sem horário = 0.
        int n = pacientes.size();
        double[] t = new double[n];
        double inicio = Double.MAX_VALUE;
        for (int a = 0; a < n; a++) {
            var h = instancia.doses().get(pacientes.get(a)).horario();
            t[a] = h == null ? 0 : h.toSecondOfDay() / 60.0;
            inicio = Math.min(inicio, t[a]);
        }
        double tMax = 0;
        for (int a = 0; a < n; a++) {
            t[a] -= inicio;
            tMax = Math.max(tMax, t[a]);
        }
        Double estabilidade = instancia.catalogo().estabilidadeHoras();
        double delta = estabilidade == null ? Double.POSITIVE_INFINITY : estabilidade * 60;
        boolean comTempo = delta < tMax;

        MPSolver solver = MPSolver.createSolver("SCIP");
        try {
            solver.setTimeLimit(LIMITE_MS);
            List<int[]> frascos = new ArrayList<>();           // {tipo, numero, cópia} de cada frasco potencial
            List<MPVariable> z = new ArrayList<>();
            List<MPVariable> tau = new ArrayList<>();
            MPObjective custo = solver.objective();
            for (int j = 0; j < tipos.size(); j++) {
                double v = tipos.get(j).volumeMg();
                long cabe = resto.stream().filter(d -> d <= v + EPS).count();
                int copias = (int) Math.min(restante[j], cabe);
                for (int c = 0; c < copias; c++) {
                    int k = frascos.size();
                    frascos.add(new int[]{j, proximo[j] + c, c});
                    z.add(solver.makeBoolVar("z_" + k));
                    custo.setCoefficient(z.get(k), tipos.get(j).custo());
                    if (c > 0) {
                        MPConstraint ordem = solver.makeConstraint(0, MPSolver.infinity());
                        ordem.setCoefficient(z.get(k - 1), 1);
                        ordem.setCoefficient(z.get(k), -1);
                    }
                    if (comTempo) {
                        MPVariable tk = solver.makeNumVar(0, tMax, "tau_" + k);
                        MPConstraint limite = solver.makeConstraint(-MPSolver.infinity(), 0);
                        limite.setCoefficient(tk, 1);
                        limite.setCoefficient(z.get(k), -tMax);
                        tau.add(tk);
                    }
                }
            }

            MPVariable[][] x = new MPVariable[n][frascos.size()];
            int[] cabem = new int[tipos.size()];               // doses anteriores que cabem em cada tipo
            for (int a = 0; a < n; a++) {
                MPConstraint uma = solver.makeConstraint(1, 1);
                for (int k = 0; k < frascos.size(); k++) {
                    int[] f = frascos.get(k);
                    if (resto.get(a) <= tipos.get(f[0]).volumeMg() + EPS && f[2] <= cabem[f[0]]) {
                        x[a][k] = solver.makeBoolVar("x_" + a + "_" + k);
                        uma.setCoefficient(x[a][k], 1);
                    }
                }
                for (int j = 0; j < tipos.size(); j++) {
                    if (resto.get(a) <= tipos.get(j).volumeMg() + EPS) {
                        cabem[j]++;
                    }
                }
            }
            MPConstraint cobre = solver.makeConstraint(resto.stream().mapToDouble(Double::doubleValue).sum(), MPSolver.infinity());
            for (int k = 0; k < frascos.size(); k++) {
                cobre.setCoefficient(z.get(k), tipos.get(frascos.get(k)[0]).volumeMg());
                MPConstraint capacidade = solver.makeConstraint(-MPSolver.infinity(), 0);
                capacidade.setCoefficient(z.get(k), -tipos.get(frascos.get(k)[0]).volumeMg());
                for (int a = 0; a < n; a++) {
                    if (x[a][k] == null) {
                        continue;
                    }
                    capacidade.setCoefficient(x[a][k], resto.get(a));
                    MPConstraint aberto = solver.makeConstraint(-MPSolver.infinity(), 0);
                    aberto.setCoefficient(x[a][k], 1);
                    aberto.setCoefficient(z.get(k), -1);
                    if (comTempo) {
                        // τ_k − t_i + M·x_ik ≤ M   e   t_i − τ_k + M·x_ik ≤ Δ + M, com M = T_max.
                        MPConstraint antes = solver.makeConstraint(-MPSolver.infinity(), t[a] + tMax);
                        antes.setCoefficient(tau.get(k), 1);
                        antes.setCoefficient(x[a][k], tMax);
                        MPConstraint dentro = solver.makeConstraint(-MPSolver.infinity(), delta + tMax - t[a]);
                        dentro.setCoefficient(tau.get(k), -1);
                        dentro.setCoefficient(x[a][k], tMax);
                    }
                }
            }
            custo.setMinimization();

            MPSolver.ResultStatus status = solver.solve();
            if (status != MPSolver.ResultStatus.OPTIMAL && status != MPSolver.ResultStatus.FEASIBLE) {
                throw new IllegalStateException("Solver não encontrou solução: " + status);
            }
            for (int k = 0; k < frascos.size(); k++) {
                if (z.get(k).solutionValue() > 0.5) {
                    abertos.add(new FrascoAberto(frascos.get(k)[0], frascos.get(k)[1]));
                }
            }
            for (int a = 0; a < n; a++) {
                for (int k = 0; k < frascos.size(); k++) {
                    if (x[a][k] != null && x[a][k].solutionValue() > 0.5) {
                        int tipo = frascos.get(k)[0];
                        alocacoes.add(new Alocacao(pacientes.get(a), tipo, frascos.get(k)[1],
                                resto.get(a) / tipos.get(tipo).volumeMg()));
                    }
                }
            }
            return new Plano(custoFixo + custo.value(), sobra(tipos, abertos, demanda),
                    status == MPSolver.ResultStatus.OPTIMAL, abertos, alocacoes);
        } finally {
            solver.delete();
        }
    }

    private static List<Apresentacao> comEstoque(List<Apresentacao> tipos, int[] estoque) {
        List<Apresentacao> out = new ArrayList<>(tipos.size());
        for (int j = 0; j < tipos.size(); j++) {
            out.add(new Apresentacao(tipos.get(j).volumeMg(), tipos.get(j).custo(), estoque[j]));
        }
        return out;
    }

    private static double sobra(List<Apresentacao> tipos, List<FrascoAberto> abertos, double demanda) {
        return abertos.stream().mapToDouble(f -> tipos.get(f.tipo()).volumeMg()).sum() - demanda;
    }
}
