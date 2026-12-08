package br.edu.ufersa.pw.agendaoncologica.application.api.medicamento.dto;

import lombok.Data;

@Data
public class UpdateMedicamentoDTO {
    private String nome = null;
    private String codigoInterno = null;
}
