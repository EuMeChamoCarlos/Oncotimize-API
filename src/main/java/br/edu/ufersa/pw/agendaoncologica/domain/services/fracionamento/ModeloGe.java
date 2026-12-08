package br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento;

import com.google.ortools.Loader;
import com.google.ortools.linearsolver.MPConstraint;
import com.google.ortools.linearsolver.MPObjective;
import com.google.ortools.linearsolver.MPSolver;
import com.google.ortools.linearsolver.MPVariable;
import java.util.ArrayList;
import java.util.List;

/**
 * Modelo original de Gê et al. (2023), eq. 7–10: múltiplas mochilas com itens fracionáveis.
 *
 * <pre>
 *   min  Σ_i Σ_j Σ_k c_j · x_ijk
 *   s.a. Σ_j Σ_k v_j · x_ijk = d_i   ∀ i      (dose exata do paciente i)
 *        Σ_i x_ijk ≤ 1               ∀ j,k    (o frasco k do tipo j pode ser dividido entre pacientes)
 *        0 ≤ x_ijk ≤ 1
 * </pre>
 *
 * O custo é o da fração usada de cada frasco, como no artigo. Ignora horário e estabilidade (o artigo trata o
 * dia como um bloco). Programação linear: resolvida com o GLOP. Lógica pura, sem Spring e sem banco.
 */
public final class ModeloGe implements ModeloFracionamento {

    public static final String NOME = "ge";
    private static final double EPS = 1e-6;

    static {
        Loader.loadNativeLibraries();
    }

    @Override
    public String nome() {
        return NOME;
    }

    @Override
    public Plano resolver(Instancia instancia) {
        List<Dose> doses = instancia.doses();
        List<Apresentacao> tipos = instancia.apresentacoes();
        double demanda = instancia.demandaMg();
        if (instancia.capacidadeMg() + EPS < demanda) {
            throw new IllegalArgumentException("Estoque total (" + instancia.capacidadeMg() + " mg) menor que a demanda (" + demanda + " mg)");
        }

        MPSolver solver = MPSolver.createSolver("GLOP");
        try {
            int n = doses.size();
            MPVariable[][][] x = new MPVariable[n][tipos.size()][];
            MPObjective custo = solver.objective();
            for (int j = 0; j < tipos.size(); j++) {
                Apresentacao t = tipos.get(j);
                // Mais que ceil(D / v_j) frascos de um tipo nunca são necessários para cobrir a demanda do dia.
                int kMax = (int) Math.min(t.estoque(), Math.ceil(demanda / t.volumeMg()));
                for (int i = 0; i < n; i++) {
                    x[i][j] = new MPVariable[kMax];
                    for (int k = 0; k < kMax; k++) {
                        x[i][j][k] = solver.makeNumVar(0, 1, "x_" + i + "_" + j + "_" + k);
                        custo.setCoefficient(x[i][j][k], t.custo());
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                double d = doses.get(i).doseMg();
                MPConstraint dose = solver.makeConstraint(d, d);
                for (int j = 0; j < tipos.size(); j++) {
                    for (MPVariable xijk : x[i][j]) {
                        dose.setCoefficient(xijk, tipos.get(j).volumeMg());
                    }
                }
            }
            for (int j = 0; j < tipos.size(); j++) {
                int kMax = n == 0 ? 0 : x[0][j].length;
                for (int k = 0; k < kMax; k++) {
                    MPConstraint frasco = solver.makeConstraint(-MPSolver.infinity(), 1);
                    for (int i = 0; i < n; i++) {
                        frasco.setCoefficient(x[i][j][k], 1);
                    }
                }
            }
            custo.setMinimization();

            MPSolver.ResultStatus status = solver.solve();
            if (status != MPSolver.ResultStatus.OPTIMAL && status != MPSolver.ResultStatus.FEASIBLE) {
                throw new IllegalStateException("Solver não encontrou solução: " + status);
            }

            List<FrascoAberto> abertos = new ArrayList<>();
            List<Alocacao> alocacoes = new ArrayList<>();
            double sobra = 0;
            for (int j = 0; j < tipos.size(); j++) {
                int kMax = n == 0 ? 0 : x[0][j].length;
                for (int k = 0; k < kMax; k++) {
                    double usado = 0;
                    for (int i = 0; i < n; i++) {
                        double f = x[i][j][k].solutionValue();
                        if (f > EPS) {
                            alocacoes.add(new Alocacao(i, j, k, Math.min(1, f)));
                            usado += f;
                        }
                    }
                    if (usado > EPS) {
                        abertos.add(new FrascoAberto(j, k));
                        sobra += (1 - Math.min(1, usado)) * tipos.get(j).volumeMg();
                    }
                }
            }
            return new Plano(custo.value(), sobra, status == MPSolver.ResultStatus.OPTIMAL, abertos, alocacoes);
        } finally {
            solver.delete();
        }
    }
}
