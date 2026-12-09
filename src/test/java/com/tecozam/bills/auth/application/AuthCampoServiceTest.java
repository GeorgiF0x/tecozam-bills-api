package com.tecozam.bills.auth.application;

import com.tecozam.bills.auth.domain.UsuarioCampo;
import com.tecozam.bills.auth.infrastructure.persistence.UsuarioCampoRepository;
import com.tecozam.bills.webauthn.domain.WebauthnCredential;
import com.tecozam.bills.webauthn.infrastructure.config.WebauthnProperties;
import com.tecozam.bills.webauthn.infrastructure.persistence.WebauthnCredentialRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AuthCampoServiceTest {

    @Mock UsuarioCampoRepository usuarioCampoRepository;
    @Mock WebauthnCredentialRepository webauthnCredentialRepository;
    @Mock WebauthnProperties webauthnProperties;
    @InjectMocks AuthCampoService service;

    private final UsuarioCampo operario = UsuarioCampo.builder().id(7L).username("op").nombre("Op").build();

    @BeforeEach
    void preparar() {
        when(usuarioCampoRepository.findByUsername("op")).thenReturn(Optional.of(operario));
        when(webauthnProperties.isEnabled()).thenReturn(true);
    }

    @Test
    @DisplayName("Un operario sin huella registrada no tiene la biometría activa: la App le ofrece activarla")
    void me_sinHuellaRegistrada_noTieneBiometria() {
        when(webauthnCredentialRepository.findActiveByUsuarioCampoId(7L)).thenReturn(Optional.empty());

        assertThat(service.me("op").webauthnEnabled()).isFalse();
    }

    @Test
    @DisplayName("Un operario con huella activa tiene la biometría activa")
    void me_conHuellaActiva_tieneBiometria() {
        when(webauthnCredentialRepository.findActiveByUsuarioCampoId(7L)).thenReturn(Optional.of(new WebauthnCredential()));

        assertThat(service.me("op").webauthnEnabled()).isTrue();
    }

    @Test
    @DisplayName("/me dice a la App si la huella está activada en el servidor, para enseñar o no sus botones")
    void me_informaDeSiLaHuellaEstaDisponible() {
        when(webauthnCredentialRepository.findActiveByUsuarioCampoId(7L)).thenReturn(Optional.empty());
        assertThat(service.me("op").biometriaDisponible()).isTrue();

        when(webauthnProperties.isEnabled()).thenReturn(false);
        assertThat(service.me("op").biometriaDisponible()).isFalse();
    }

    @Test
    @DisplayName("La huella viene desactivada si el .env no la activa (el cliente no la quiere por ahora)")
    void huellaDesactivadaPorDefecto() {
        assertThat(new WebauthnProperties().isEnabled()).isFalse();
    }

    @Test
    @DisplayName("Con la biometría desactivada en el servidor, nadie la tiene activa aunque tenga huella")
    void me_biometriaDesactivadaEnElServidor_noTieneBiometria() {
        when(webauthnProperties.isEnabled()).thenReturn(false);
        when(webauthnCredentialRepository.findActiveByUsuarioCampoId(7L)).thenReturn(Optional.of(new WebauthnCredential()));

        assertThat(service.me("op").webauthnEnabled()).isFalse();
    }
}
