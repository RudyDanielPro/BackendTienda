package com.gestion.clientes.Entidades;

public enum EstadoPedido {

    PENDIENTE(false),

    APROBADO(true),

    APROBADO_SIN_REBAJAR(false),

    NO_APROBADO(false);

    private final boolean descuentaInventario;

    EstadoPedido(boolean descuentaInventario) {

        this.descuentaInventario = descuentaInventario;
    }

    public boolean isDescuentaInventario() {

        return descuentaInventario;
    }
}