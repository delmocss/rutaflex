# Despliegue (una VM con Docker Compose)

Toda la aplicacion corre en una sola VM: Caddy (HTTPS + frontend + `/api`), `route-api`, `optimizer-service`,
Kafka (KRaft) y PostGIS. Solo Caddy publica puertos (80 y 443).

## 1. La VM (Oracle Cloud Always Free)

1. Crear la cuenta en https://www.oracle.com/cloud/free/ (pide tarjeta solo para verificar; las condiciones del
   plan gratuito cambian, comprobarlas en la pagina).
2. Crear una instancia: imagen **Ubuntu 22.04/24.04**, forma **VM.Standard.A1.Flex** (ARM) con 2 OCPU y 12 GB
   (el limite gratuito es 4 OCPU / 24 GB), IP publica y tu clave SSH.
   Si dice "Out of capacity", probar otro dominio de disponibilidad o reintentar mas tarde.
3. En la lista de seguridad de la subred (VCN), permitir entrada TCP **80** y **443**.
4. En la VM, abrir tambien el cortafuegos del sistema:
   ```bash
   sudo iptables -I INPUT -p tcp --dport 80 -j ACCEPT
   sudo iptables -I INPUT -p tcp --dport 443 -j ACCEPT
   sudo netfilter-persistent save
   ```

## 2. Docker y el codigo

```bash
curl -fsSL https://get.docker.com | sudo sh && sudo usermod -aG docker $USER   # volver a entrar por SSH
git clone https://github.com/delmocss/rutaflex.git && cd rutaflex
cp deploy/.env.example deploy/.env && nano deploy/.env
```

En `deploy/.env`: `SITE_ADDRESS` = `<ip con guiones>.sslip.io` (p. ej. `203-0-113-7.sslip.io`, sin comprar
dominio), `POSTGRES_PASSWORD`, y `RUTAFLEX_JWT_SECRET` (`openssl rand -base64 48`).

## 3. Arrancar y actualizar

```bash
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env up -d --build
docker compose -f deploy/docker-compose.prod.yml --env-file deploy/.env ps
```

La primera construccion tarda unos minutos (Maven y npm). Para actualizar: `git pull` y repetir el `up -d --build`.
Los datos (Postgres, Kafka, certificados) viven en volumenes y sobreviven a las actualizaciones.

## 4. Cuentas

- **Demo publica** (`RUTAFLEX_DEMO_USERS=true`, y `RUTAFLEX_SAMPLE_DATA=true` para cargar el almacen y las paradas de ejemplo): `coordinador` y `repartidor1..4`, clave publica `rutaflex-demo`.
  Se niega a arrancar si la base ya tiene cuentas reales.
- **Instalacion real**: `RUTAFLEX_DEMO_USERS=false` y `RUTAFLEX_BOOTSTRAP_USERNAME/PASSWORD` crean el primer
  coordinador (solo si no hay usuarios); desde la interfaz se crean los demas.

## 5. Comprobaciones

```bash
curl -s https://$SITE_ADDRESS/api/auth/login -H 'content-type: application/json' \
  -d '{"username":"coordinador","password":"rutaflex-demo"}'   # 200 con token
docker compose -f deploy/docker-compose.prod.yml logs --tail 50 route-api optimizer-service
```

`/actuator` no se expone fuera de la VM (Caddy solo reenvia `/api/*`).
