package br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento;

import br.edu.ufersa.pw.agendaoncologica.domain.services.fracionamento.ModeloFracionamento.Apresentacao;
import com.google.ortools.Loader;
import com.google.ortools.linearsolver.MPConstraint;
import com.google.ortools.linearsolver.MPObjective;
import com.google.ortools.linearsolver.MPSolver;
import com.google.ortools.linearsolver.MPVariable;
import java.util.List;

/**
 * Linha de base comum a todos os modelos: cada paciente compra, só para si, a combinação de frascos inteiros mais
 * barata que cobre a dose (min Σ c_j · n_j, com Σ v_j · n_j ≥ d e n_j inteiro), sem dividir frasco com ninguém.
 * A economia de um plano é a diferença para esta linha de base, a mesma para qualquer modelo.
 */
public final class LinhaDeBase {

    static {
        Loader.loadNativeLibraries();
    }

    private LinhaDeBase() {
    }

    // ponytail: cada paciente vê o estoque cheio (não desconta o que o anterior usou); descontar se precisar respeitar estoque
    public static double semCompartilhar(List<Double> doses, List<Apresentacao> tipos) {
        return doses.stream().mapToDouble(d -> sozinho(d, tipos)).sum();
    }

    static double sozinho(double dose, List<Apresentacao> tipos) {
        int[] n = combinacao(dose, tipos);
        double custo = 0;
        for (int j = 0; j < n.length; j++) {
            custo += n[j] * tipos.get(j).custo();
        }
        return custo;
    }

    /** Quantos frascos inteiros de cada apresentação formam a combinação mais barata que cobre a dose. */
    public static int[] combinacao(double dose, List<Apresentacao> tipos) {
        MPSolver solver = MPSolver.createSolver("SCIP");
        try {
            MPConstraint cobre = solver.makeConstraint(dose, MPSolver.infinity());
            MPObjective custo = solver.objective();
            MPVariable[] n = new MPVariable[tipos.size()];
            for (int j = 0; j < tipos.size(); j++) {
                Apresentacao t = tipos.get(j);
                n[j] = solver.makeIntVar(0, Math.min(t.estoque(), Math.ceil(dose / t.volumeMg())), "n_" + j);
                cobre.setCoefficient(n[j], t.volumeMg());
                custo.setCoefficient(n[j], t.custo());
            }
            custo.setMinimization();
            MPSolver.ResultStatus status = solver.solve();
            if (status != MPSolver.ResultStatus.OPTIMAL && status != MPSolver.ResultStatus.FEASIBLE) {
                throw new IllegalStateException("Sem combinação de frascos para " + dose + " mg: " + status);
            }
            int[] quantos = new int[n.length];
            for (int j = 0; j < n.length; j++) {
                quantos[j] = (int) Math.round(n[j].solutionValue());
            }
            return quantos;
        } finally {
            solver.delete();
        }
    }
}
