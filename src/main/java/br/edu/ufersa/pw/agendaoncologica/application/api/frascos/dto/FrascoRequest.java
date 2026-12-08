package br.edu.ufersa.pw.agendaoncologica.application.api.frascos.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class FrascoRequest {
    @NotNull(message = "O volume é obrigatório")
    @Positive(message = "O volume deve ser maior que zero")
    private Double volumeMg;

    @NotNull(message = "O custo é obrigatório")
    @Positive(message = "O custo deve ser maior que zero")
    private Double custo;

    @NotNull(message = "O estoque é obrigatório")
    @PositiveOrZero(message = "O estoque não pode ser negativo")
    private Integer quantidadeEstoque;

    @Size(max = 255, message = "A descrição tem no máximo 255 caracteres")
    private String descricaoTasy;
}
