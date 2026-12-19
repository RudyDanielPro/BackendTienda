package com.gestion.clientes.Servicios;

import com.gestion.clientes.DTO.PedidoResponseDTO;

import com.resend.Resend;
import com.resend.services.emails.model.CreateEmailOptions;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import org.springframework.web.util.HtmlUtils;

@Service
public class EmailService {

    private static final Logger logger =
            LoggerFactory.getLogger(EmailService.class);

    private final String resendApiKey;

    private final String emailAdministrador;

    private final String emailRemitente;

    public EmailService(

            @Value("${resend.api.key}")
            String resendApiKey,

            @Value("${PEDIDOS_EMAIL_ADMIN:}")
            String emailAdministrador,

            @Value("${PEDIDOS_EMAIL_FROM:onboarding@resend.dev}")
            String emailRemitente
    ) {

        this.resendApiKey = resendApiKey;

        this.emailAdministrador = emailAdministrador;

        this.emailRemitente = emailRemitente;
    }

    // Evento generado al registrar un nuevo pedido.

    public record PedidoCreado(

            PedidoResponseDTO pedido

    ) {}

    // ============================================
    // ENVIAR CORREO DESPUES DE GUARDAR EL PEDIDO
    // ============================================

    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT
    )
    public void notificarPedidoCreado(

            PedidoCreado evento
    ) {

        if (evento == null || evento.pedido() == null) {

            return;
        }

        enviarNotificacionAdmin(evento.pedido());
    }

    // ============================================
    // NOTIFICAR AL ADMINISTRADOR
    // ============================================

    public void enviarNotificacionAdmin(

            PedidoResponseDTO pedido
    ) {

        if (emailAdministrador.isBlank()) {

            logger.warn(
                    "No se ha configurado PEDIDOS_EMAIL_ADMIN."
            );

            return;
        }

        try {

            Resend resend = new Resend(resendApiKey);

            String asunto =

                    "Nuevo pedido "

                    + pedido.numero()

                    + " - Canastilla de Anyi Fashion";

            String contenido = generarContenido(pedido);

            CreateEmailOptions email =
                    CreateEmailOptions.builder()

                            .from(emailRemitente)

                            .to(emailAdministrador)

                            .subject(asunto)

                            .html(contenido)

                            .build();

            resend.emails().send(email);

            logger.info(

                    "Notificación enviada para el pedido {}",

                    pedido.numero()
            );

        } catch (Exception e) {

            // Un fallo de correo no cancela un pedido
            // que ya se encuentra guardado.

            logger.warn(

                    "No se pudo enviar el correo del pedido {}",

                    pedido.numero()
            );
        }
    }

    // ============================================
    // GENERAR CONTENIDO DEL CORREO
    // ============================================

    private String generarContenido(

            PedidoResponseDTO pedido
    ) {

        StringBuilder html = new StringBuilder();

        html.append("<h2>Canastilla de Anyi Fashion</h2>");

        html.append("<h3>Nuevo pedido registrado: ")

                .append(escapar(pedido.numero()))

                .append("</h3>");

        html.append("<p><strong>Estado:</strong> ")

                .append(escapar(pedido.estado()))

                .append("</p>");

        // Datos básicos del cliente.

        html.append("<h3>Cliente</h3>");

        html.append("<p>")

                .append(escapar(pedido.nombre()))

                .append(" ")

                .append(escapar(pedido.apellido()))

                .append("</p>");

        // Productos.

        html.append("<h3>Productos solicitados</h3>");

        html.append("<ul>");

        for (PedidoResponseDTO.DetalleProductoDTO detalle
                : pedido.productos()) {

            html.append("<li><strong>")

                    .append(escapar(detalle.nombre()))

                    .append("</strong>");

            if (detalle.talla() != null

                    && !detalle.talla().isBlank()

                    && !"Unidad".equalsIgnoreCase(
                            detalle.talla().trim()
                    )) {

                html.append(" | Talla: ")

                        .append(escapar(detalle.talla()));
            }

            if (detalle.color() != null
                    && !detalle.color().isBlank()) {

                html.append(" | Color: ")

                        .append(escapar(detalle.color()));
            }

            html.append(" | Cantidad: ")

                    .append(detalle.cantidad());

            html.append(" | Subtotal: ")

                    .append(
                            detalle.subtotal()
                                    .toPlainString()
                    )

                    .append(" USD");

            html.append("</li>");
        }

        html.append("</ul>");

        // Subtotal.

        html.append("<p><strong>Subtotal de productos: ")

                .append(
                        pedido.subtotalProductos()
                                .toPlainString()
                )

                .append(" USD</strong></p>");

        // Modalidad de entrega.

        if (pedido.pagaMensajeria()) {

            html.append("<p><strong>Entrega:</strong> ")

                    .append("Mensajería a domicilio</p>");

            if (pedido.costoMensajeria() != null) {

                html.append(
                        "<p><strong>Mensajería:</strong> "
                )

                        .append(
                                pedido.costoMensajeria()
                                        .toPlainString()
                        )

                        .append(" CUP</p>");

            } else {

                html.append(

                        "<p>Mensajería pendiente de cotización.</p>"
                );
            }

        } else {

            html.append(

                    "<p><strong>Entrega:</strong> "
                    + "Recogida en tienda.</p>"
            );
        }

        // Aviso sobre el inventario.

        html.append(

                "<p>El pedido se encuentra registrado. "
                + "Las existencias no han sido descontadas.</p>"
        );

        html.append(

                "<p>Acceda al panel administrativo "
                + "para revisar y gestionar el vale.</p>"
        );

        html.append(

                "<p><a href='"
                + "https://canastilla-de-anyi-fashion.carshop.cu/admin"
                + "'>Abrir panel administrativo</a></p>"
        );

        return html.toString();
    }

    // ============================================
    // PROTEGER EL CONTENIDO HTML
    // ============================================

    private String escapar(String valor) {

        return valor == null

                ? ""

                : HtmlUtils.htmlEscape(valor);
    }
}