package com.gestion.clientes.Servicios;

import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
public class TarifaMensajeriaService {

    // Redondear siempre hacia arriba.
    public BigDecimal calcularKilometrosFacturables(
            BigDecimal distanciaKm) {

        if (distanciaKm == null ||
                distanciaKm.signum() < 0) {

            throw new IllegalArgumentException(
                "La distancia no es válida."
            );
        }

        return distanciaKm.setScale(
            0, RoundingMode.CEILING
        );
    }

    // Calcular el costo de mensajería en CUP.
    public BigDecimal calcularCosto(
            BigDecimal distanciaKm) {

        BigDecimal kilometros =
            calcularKilometrosFacturables(distanciaKm);

        BigDecimal costo;

        if (kilometros.compareTo(
                BigDecimal.ONE) <= 0) {

            costo = new BigDecimal("1000");

        } else if (kilometros.compareTo(
                new BigDecimal("4")) <= 0) {

            costo = new BigDecimal("2000");

        } else if (kilometros.compareTo(
                new BigDecimal("8")) <= 0) {

            costo = new BigDecimal("2500");

        } else {

            costo = kilometros.multiply(
                new BigDecimal("300")
            );
        }

        return costo.setScale(2);
    }
}