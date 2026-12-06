"""Where the fitting tools read and write.

APPLE_EMOJI: a folder of Apple's 160 px emoji images, named <name>_<code points>.png (as Emojipedia
names them, e.g. face-with-tears-of-joy_1f602.png). They are Apple's art and are not in the repository.
TELEGRAM_TGS: a folder of Telegram's animated emoji, unzipped to Lottie JSON and named as tgrigs.py
names them (sob.json, thumbs.json, ...). They are Telegram's and are not in the repository either.
FIT_WORK: a folder for the fits and their comparison images (default: work/ next to this file)."""
import os

HERE = os.path.dirname(os.path.abspath(__file__))
APPLE = os.environ.get('APPLE_EMOJI', os.path.join(HERE, 'apple')) + os.sep
WORK = os.environ.get('FIT_WORK', os.path.join(HERE, 'work')) + os.sep
ART = os.path.join(HERE, os.pardir, 'emoji-art') + os.sep
TELEGRAM = os.environ.get('TELEGRAM_TGS', os.path.join(HERE, 'telegram')) + os.sep
ANIM = os.path.join(HERE, os.pardir, 'emoji-anim')
STICKERS = os.path.join(HERE, os.pardir)
os.makedirs(WORK + 'art', exist_ok=True)
