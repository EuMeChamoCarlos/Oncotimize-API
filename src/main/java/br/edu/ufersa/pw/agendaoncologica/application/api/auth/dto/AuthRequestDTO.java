package br.edu.ufersa.pw.agendaoncologica.application.api.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record AuthRequestDTO(@NotBlank String username, @NotBlank String password) {
}
