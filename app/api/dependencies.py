# app/api/dependencies.py
import hmac

from fastapi import Depends, Header, HTTPException, status
from fastapi.security import HTTPBearer, HTTPAuthorizationCredentials
from app.core.config import settings
from app.core.database import SessionLocal
from app.core import redis_client, tokens
from app.models.user import User

security = HTTPBearer()


def verify_internal_token(x_internal_token: str = Header(None)) -> None:
    """
    Guard para rutas /internal/* consumidas por otros microservicios
    (no por el usuario final). Ver INTERNAL_SERVICE_TOKEN en config.py.
    """
    # compare_digest: el tiempo de la comparación no revela cuántos caracteres acertó.
    if (not settings.INTERNAL_SERVICE_TOKEN or not x_internal_token
            or not hmac.compare_digest(x_internal_token, settings.INTERNAL_SERVICE_TOKEN)):
        raise HTTPException(status.HTTP_401_UNAUTHORIZED, "Invalid internal token")


def get_current_user(
    credentials: HTTPAuthorizationCredentials = Depends(security),
) -> User:
    """
    Valida el JWT, verifica blacklist en Redis y devuelve el usuario.
    """
    credentials_exception = HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail="Could not validate credentials",
        headers={"WWW-Authenticate": "Bearer"},
    )

    token = credentials.credentials

    # Check Redis blacklist — token invalidated by auth-service on logout
    if redis_client.is_blacklisted(token):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Token has been invalidated. Please login again.",
            headers={"WWW-Authenticate": "Bearer"},
        )

    # Firma (RS256), emisor, vencimiento y que sea de acceso: el refresh solo sirve en auth-service.
    claims = tokens.access_claims(token)
    if claims is None:
        raise credentials_exception
    user_email: str = claims["sub"]

    # Conexión corta: la petición puede tener que esperar su turno, y no debe retenerla.
    with SessionLocal() as db:
        user = db.query(User).filter(User.email == user_email, User.is_active == True).first()
    if not user:
        raise credentials_exception

    return user
